package com.minecraftcitiesnetwork.craftlink.poll;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Runs a cycle, then schedules the next after the delay the poller asks for. Everything here runs on
 * the one CraftLink thread (the single thread of {@code pool}), so cycles never overlap and there is
 * only ever one chain of them. The loop ends only when CraftLink is stopping: anything else a cycle
 * throws, even an error such as a class that no longer loads after the jar was replaced, is logged
 * and backs off.
 */
public final class PollLoop {

    private final ScheduledExecutorService pool;
    private final Poller poller;
    private final Logger logger;
    // The next cycle. Written only on the CraftLink thread.
    private @Nullable ScheduledFuture<?> next;

    /** @param pool a single-thread executor: the CraftLink thread */
    public PollLoop(@NotNull ScheduledExecutorService pool, @NotNull Poller poller, @NotNull Logger logger) {
        this.pool = pool;
        this.poller = poller;
        this.logger = logger;
    }

    /** Queues the first cycle, which starts with a handshake. */
    public void start() {
        this.pool.execute(this::run);
    }

    /**
     * Applies new settings and reconnects with a fresh backoff, bringing the next cycle forward rather
     * than waiting out the old delay. All of it runs on the CraftLink thread, between cycles, so a
     * cycle never sees the settings change half-way. Completes once done; fails when CraftLink is
     * stopping. With no cycle scheduled yet, the first one is still queued and starts with a
     * handshake anyway.
     *
     * @param applySettings swaps the new settings in
     */
    public @NotNull CompletableFuture<Void> reconnect(@NotNull Runnable applySettings) {
        try {
            return CompletableFuture.runAsync(() -> {
                applySettings.run();
                this.poller.reconnect();
                ScheduledFuture<?> scheduled = this.next;
                if (scheduled != null && scheduled.cancel(false)) {
                    schedule(0);
                }
            }, this.pool);
        } catch (RejectedExecutionException stopping) {
            return CompletableFuture.failedFuture(stopping);
        }
    }

    private void run() {
        long delay;
        try {
            delay = this.poller.pollOnce();
        } catch (Throwable ex) {
            if (this.poller.stopping()) {
                return;
            }
            this.logger.log(Level.SEVERE, "A CraftLink sync cycle failed unexpectedly; trying again later.", ex);
            delay = this.poller.recordUnexpectedFailure();
        }
        if (!this.poller.stopping()) {
            schedule(delay);
        }
    }

    private void schedule(long delaySeconds) {
        try {
            this.next = this.pool.schedule(this::run, delaySeconds, TimeUnit.SECONDS);
        } catch (RejectedExecutionException stopping) {
            // The plugin is shutting down; there is nothing to schedule.
            this.logger.fine("Not scheduling another poll: CraftLink is stopping.");
        }
    }
}
