package com.minecraftcitiesnetwork.craftlink.libertybans;

import com.minecraftcitiesnetwork.craftlink.Stopping;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentSource;
import java.time.Duration;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.jetbrains.annotations.NotNull;

/** Waits for LibertyBans' answers until one shared deadline, and turns what goes wrong into an outage or a stop. */
final class LibertyBansAnswers {

    private final Duration limit;
    private final long deadline;

    /** The limit counts from now. */
    LibertyBansAnswers(@NotNull Duration limit) {
        this.limit = limit;
        this.deadline = System.nanoTime() + limit.toNanos();
    }

    static <T> @NotNull T ask(@NotNull Supplier<T> question) {
        try {
            return question.get();
        } catch (RejectedExecutionException restarting) {
            // LibertyBans' threads are stopped while it restarts.
            throw unusable(restarting);
        }
    }

    /** Throws {@link PunishmentSource.Unavailable} when no answer comes in time, with a {@link TimeoutException}, or it fails. */
    <T> @NotNull T await(@NotNull CompletionStage<T> answer) {
        try {
            return get(answer);
        } catch (TimeoutException slow) {
            throw new PunishmentSource.Unavailable("LibertyBans took over " + this.limit.toSeconds() + " seconds to answer", slow);
        } catch (ExecutionException failed) {
            throw unusable(failed.getCause());
        }
    }

    /** An answer that is already there is returned even when the deadline has passed. */
    <T> @NotNull T get(@NotNull CompletionStage<T> answer) throws TimeoutException, ExecutionException {
        try {
            return answer.toCompletableFuture().get(Math.max(0, this.deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (InterruptedException ex) {
            throw Stopping.interrupted(ex);
        } catch (CancellationException cancelled) {
            // LibertyBans gave up on it. To the sync, this exception would mean that CraftLink is stopping.
            throw new ExecutionException(cancelled);
        }
    }

    private static @NotNull PunishmentSource.Unavailable unusable(@NotNull Throwable cause) {
        return new PunishmentSource.Unavailable("LibertyBans couldn't use its database", cause);
    }
}
