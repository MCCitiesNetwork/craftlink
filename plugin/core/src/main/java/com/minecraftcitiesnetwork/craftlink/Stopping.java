package com.minecraftcitiesnetwork.craftlink;

import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Supplier;
import org.jetbrains.annotations.NotNull;

/** How the sync loop says "the plugin is stopping": a {@link CancellationException}, never a failure. */
public final class Stopping {

    private Stopping() {
    }

    /** An interrupted wait anywhere in the loop. Keeps the thread's interrupt flag set for the caller. */
    public static @NotNull CancellationException interrupted(@NotNull InterruptedException interrupted) {
        Thread.currentThread().interrupt();
        return because(interrupted);
    }

    /** A stop that something else revealed: an interrupt, or an executor refusing a task. */
    public static @NotNull CancellationException because(@NotNull Throwable cause) {
        CancellationException stopping = now();
        stopping.initCause(cause);
        return stopping;
    }

    public static @NotNull CancellationException now() {
        return new CancellationException("CraftLink is stopping");
    }

    /**
     * {@link CompletableFuture#supplyAsync}, except that an executor refusing the task (it has been
     * shut down) gives a future failed with the usual stop, a {@link CancellationException} whose
     * cause is the refusal, instead of throwing: a refused task means CraftLink is stopping.
     */
    public static <T> @NotNull CompletableFuture<T> supplyAsync(@NotNull Executor executor, @NotNull Supplier<T> work) {
        try {
            return CompletableFuture.supplyAsync(work, executor);
        } catch (RejectedExecutionException refused) {
            return CompletableFuture.failedFuture(because(refused));
        }
    }
}
