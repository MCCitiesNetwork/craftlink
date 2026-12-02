package com.minecraftcitiesnetwork.craftlink.poll;

import com.minecraftcitiesnetwork.craftlink.Stopping;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.jetbrains.annotations.NotNull;

/**
 * Hands work to another thread, on a server the main thread, and waits for it until a deadline.
 * Either the work starts before the deadline, or it never runs: the task checks the clock itself
 * when it starts, so even a stall that freezes every thread can't make it run late, after another
 * server may have taken the job over. Work that has started is waited for to the end.
 *
 * <p>{@link #stop()} calls off every handoff that hasn't started, at once: a plugin being disabled
 * can't run main-thread work any more, so there is nothing to wait for. An interrupted wait calls
 * its own handoff off. Both throw a {@link java.util.concurrent.CancellationException}.
 */
public final class Handoff {

    private final Executor executor;
    private final Clock clock;
    private final Set<Pending<?>> pending = ConcurrentHashMap.newKeySet();
    private volatile boolean stopped;

    public Handoff(@NotNull Executor executor, @NotNull Clock clock) {
        this.executor = executor;
        this.clock = clock;
    }

    /** @throws TimeoutException when the work didn't start before the deadline; it then never runs */
    public void run(@NotNull Runnable work, @NotNull Instant deadline) throws TimeoutException {
        call(() -> {
            work.run();
            return null;
        }, deadline);
    }

    /**
     * @return what the work returned; an exception or error it threw is thrown here
     * @throws TimeoutException when the work didn't start before the deadline; it then never runs
     */
    public <T> T call(@NotNull Supplier<T> work, @NotNull Instant deadline) throws TimeoutException {
        if (this.stopped) {
            throw Stopping.now();
        }
        if (!this.clock.instant().isBefore(deadline)) {
            throw new TimeoutException("The deadline had passed before the work was handed over");
        }
        Pending<T> handoff = new Pending<>();
        this.pending.add(handoff);
        try {
            try {
                this.executor.execute(() -> handoff.start(work, deadline, this.clock));
            } catch (RejectedExecutionException refused) {
                CancellationException stopping = Stopping.now();
                stopping.initCause(refused);
                throw stopping;
            }
            if (this.stopped) {
                handoff.callOff();
            }
            return handoff.await(Duration.between(this.clock.instant(), deadline));
        } finally {
            this.pending.remove(handoff);
        }
    }

    /** Calls off every handoff that hasn't started, and refuses new ones. Safe from any thread. */
    public void stop() {
        this.stopped = true;
        this.pending.forEach(Pending::callOff);
    }

    /** One handoff: taken by whichever comes first, the task starting or the caller giving up. */
    private static final class Pending<T> {

        private final AtomicBoolean taken = new AtomicBoolean();
        private final CompletableFuture<T> result = new CompletableFuture<>();

        void start(@NotNull Supplier<T> work, @NotNull Instant deadline, @NotNull Clock clock) {
            if (!this.taken.compareAndSet(false, true)) {
                return;
            }
            if (!clock.instant().isBefore(deadline)) {
                this.result.completeExceptionally(new TimeoutException("The work started after its deadline"));
                return;
            }
            try {
                this.result.complete(work.get());
            } catch (Throwable ex) {
                this.result.completeExceptionally(ex);
            }
        }

        void callOff() {
            if (this.taken.compareAndSet(false, true)) {
                this.result.completeExceptionally(Stopping.now());
            }
        }

        T await(@NotNull Duration timeLeft) throws TimeoutException {
            try {
                try {
                    return this.result.get(Math.max(0, timeLeft.toNanos()), TimeUnit.NANOSECONDS);
                } catch (TimeoutException ex) {
                    if (this.taken.compareAndSet(false, true)) {
                        throw ex;
                    }
                    // It started just in time, or was called off: either way the result is coming.
                    return this.result.get();
                }
            } catch (InterruptedException ex) {
                this.taken.set(true);
                throw Stopping.interrupted(ex);
            } catch (ExecutionException ex) {
                switch (ex.getCause()) {
                    case TimeoutException late -> throw late;
                    case RuntimeException runtime -> throw runtime;
                    case Error error -> throw error;
                    default -> throw new AssertionError("Handed-off work can't throw a checked exception", ex.getCause());
                }
            }
        }
    }
}
