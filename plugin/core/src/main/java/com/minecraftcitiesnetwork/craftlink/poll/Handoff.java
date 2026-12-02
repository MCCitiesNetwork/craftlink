package com.minecraftcitiesnetwork.craftlink.poll;

import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.jetbrains.annotations.NotNull;

/**
 * Runs work on another thread, usually the server's main thread, and waits for it until a deadline.
 * Either the work starts before the deadline, or it never runs: the task checks the clock itself
 * when it starts, so even a stall that freezes every thread can't make it run late, after another
 * server may have taken the job over. Work that has started is waited for to the end.
 *
 * <p>An interrupted wait means the plugin is stopping: the work is called off if it hasn't
 * started, and a {@link java.util.concurrent.CancellationException} is thrown.
 */
public final class Handoff {

    private Handoff() {
    }

    /** @throws TimeoutException when the work didn't start before the deadline; it then never runs */
    public static void run(@NotNull Executor executor, @NotNull Runnable work, @NotNull Instant deadline,
                           @NotNull Clock clock) throws TimeoutException {
        call(executor, () -> {
            work.run();
            return null;
        }, deadline, clock);
    }

    /**
     * @return what the work returned; an exception it threw is thrown here
     * @throws TimeoutException when the work didn't start before the deadline; it then never runs
     */
    public static <T> T call(@NotNull Executor executor, @NotNull Supplier<T> work, @NotNull Instant deadline,
                             @NotNull Clock clock) throws TimeoutException {
        if (!clock.instant().isBefore(deadline)) {
            throw new TimeoutException("The deadline had passed before the work was handed over");
        }
        // Taken by whichever comes first: the task starting, or the caller giving up.
        AtomicBoolean taken = new AtomicBoolean();
        CompletableFuture<T> result = new CompletableFuture<>();
        executor.execute(() -> {
            if (!taken.compareAndSet(false, true)) {
                return;
            }
            if (!clock.instant().isBefore(deadline)) {
                result.completeExceptionally(new TimeoutException("The work started after its deadline"));
                return;
            }
            try {
                result.complete(work.get());
            } catch (RuntimeException | Error ex) {
                result.completeExceptionally(ex);
            }
        });
        try {
            try {
                return result.get(Math.max(0, Duration.between(clock.instant(), deadline).toNanos()), TimeUnit.NANOSECONDS);
            } catch (TimeoutException ex) {
                if (taken.compareAndSet(false, true)) {
                    throw ex;
                }
                // It started just in time, so let it finish.
                return result.get();
            }
        } catch (InterruptedException ex) {
            taken.compareAndSet(false, true);
            throw ForumApi.stopping(ex);
        } catch (ExecutionException ex) {
            if (ex.getCause() instanceof TimeoutException late) {
                throw late;
            }
            if (ex.getCause() instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (ex.getCause() instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException(ex.getCause());
        }
    }
}
