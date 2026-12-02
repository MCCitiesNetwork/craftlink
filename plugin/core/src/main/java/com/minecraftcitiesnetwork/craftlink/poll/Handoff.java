package com.minecraftcitiesnetwork.craftlink.poll;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.jetbrains.annotations.NotNull;

/**
 * Runs work on another thread, on a server the main thread, and waits for it for at most a limit.
 * Either the work runs to the end, or it never runs: a task still queued when the limit passes is
 * called off, so it can't run late after the caller gave up on it (a frozen server must not run a
 * job's commands after another server took the job over).
 */
public final class Handoff {

    private Handoff() {
    }

    /** @throws TimeoutException when the work hadn't started within the limit; it then never runs */
    public static void run(@NotNull Executor executor, @NotNull Runnable work, @NotNull Duration limit)
            throws TimeoutException, InterruptedException {
        call(executor, () -> {
            work.run();
            return null;
        }, limit);
    }

    /**
     * @return what the work returned; an exception it threw is thrown here
     * @throws TimeoutException when the work hadn't started within the limit; it then never runs
     */
    public static <T> T call(@NotNull Executor executor, @NotNull Supplier<T> work, @NotNull Duration limit)
            throws TimeoutException, InterruptedException {
        // Taken by whichever comes first: the task starting, or the caller giving up.
        AtomicBoolean taken = new AtomicBoolean();
        CompletableFuture<T> result = new CompletableFuture<>();
        executor.execute(() -> {
            if (!taken.compareAndSet(false, true)) {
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
                return result.get(Math.max(0, limit.toNanos()), TimeUnit.NANOSECONDS);
            } catch (TimeoutException ex) {
                if (taken.compareAndSet(false, true)) {
                    throw ex;
                }
                // It started just in time, so let it finish.
                return result.get();
            }
        } catch (ExecutionException ex) {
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
