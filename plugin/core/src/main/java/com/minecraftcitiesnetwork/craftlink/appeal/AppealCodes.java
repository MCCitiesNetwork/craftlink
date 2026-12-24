package com.minecraftcitiesnetwork.craftlink.appeal;

import com.minecraftcitiesnetwork.craftlink.Outage;
import com.minecraftcitiesnetwork.craftlink.forum.AppealCode;
import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.poll.ConnectionStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Finds what to show a banned player who tries to join. The login waits for it, and other players'
 * logins may share its thread, so this gives up early rather than late: it asks nothing while the
 * forum is known to be down, only {@link #PLACES} look at once and the rest get nothing, and an
 * answer is kept for a while, so that joining again and again costs nothing. Thread-safe.
 */
public final class AppealCodes {

    private static final int PLACES = 4;
    private static final Duration KEPT = Duration.ofSeconds(30);
    /** How long nobody is asked about after the forum said that it takes no appeals. */
    private static final Duration OFF = Duration.ofMinutes(5);

    private final ForumApi forum;
    private final Supplier<ConnectionStatus> connection;
    private final Executor requests;
    private final Clock clock;
    private final Logger logger;
    private final Semaphore places = new Semaphore(PLACES);
    private volatile Memory memory = new Memory();

    /** @param requests runs each lookup, so that a login can stop waiting for it */
    public AppealCodes(@NotNull ForumApi forum, @NotNull Supplier<ConnectionStatus> connection, @NotNull Executor requests,
                       @NotNull Clock clock, @NotNull Logger logger) {
        this.forum = forum;
        this.connection = connection;
        this.requests = requests;
        this.clock = clock;
        this.logger = logger;
    }

    /**
     * Empty when there is nothing to add. Never throws, and never takes longer than the limit.
     *
     * @param ownBan whether a ban that keeps the player out was given to them, not only to their
     *               address or to someone who shares it; called on another thread, and interrupted when
     *               the limit is reached
     */
    public @NotNull Optional<AppealCode> forBanned(@NotNull UUID player, @NotNull String name, @NotNull Supplier<Boolean> ownBan,
                                                   @NotNull Duration limit) {
        long deadline = System.nanoTime() + limit.toNanos();
        // One memory throughout, so an answer that comes after a reload isn't kept for the new settings.
        Memory current = this.memory;
        try {
            ConnectionStatus status = this.connection.get();
            Instant now = this.clock.instant();
            if (status.state() != ConnectionStatus.State.CONNECTED || status.backingOff() || now.isBefore(current.offUntil)) {
                return Optional.empty();
            }
            Kept kept = current.answers.get(player);
            if (kept != null && now.isBefore(kept.until())) {
                return Optional.ofNullable(kept.code());
            }
            if (!this.places.tryAcquire()) {
                return Optional.empty();
            }
            return await(start(new FutureTask<>(() -> find(current, player, name, ownBan, deadline))), deadline);
        } catch (RuntimeException | LinkageError failure) {
            logOnce(current, failure);
            return Optional.empty();
        }
    }

    /** New settings are in force: forgets what the forum said. */
    public void forget() {
        this.memory = new Memory();
    }

    /** Gives the place back when the work ends, not when the login stops waiting for it. */
    private @NotNull FutureTask<Optional<AppealCode>> start(@NotNull FutureTask<Optional<AppealCode>> lookup) {
        try {
            this.requests.execute(() -> {
                try {
                    lookup.run();
                } finally {
                    this.places.release();
                }
            });
        } catch (RejectedExecutionException stopping) {
            this.places.release();
            throw stopping;
        }
        return lookup;
    }

    private static @NotNull Optional<AppealCode> await(@NotNull FutureTask<Optional<AppealCode>> lookup, long deadline) {
        try {
            return lookup.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (TimeoutException slow) {
            lookup.cancel(true);
        } catch (InterruptedException interrupted) {
            lookup.cancel(true);
            Thread.currentThread().interrupt();
        } catch (ExecutionException impossible) {
            // The lookup deals with its own failures.
            throw new IllegalStateException(impossible);
        }
        return Optional.empty();
    }

    /** Runs on the request executor. A failure isn't kept, because the next try may work. */
    private @NotNull Optional<AppealCode> find(@NotNull Memory current, @NotNull UUID player, @NotNull String name,
                                               @NotNull Supplier<Boolean> ownBan, long deadline) {
        try {
            if (!ownBan.get()) {
                keep(current, player, null);
                return Optional.empty();
            }
            Duration left = Duration.ofNanos(deadline - System.nanoTime());
            if (!left.isPositive()) {
                return Optional.empty();
            }
            Optional<AppealCode> answer = this.forum.requestAppealCode(player, name, left);
            if (answer.isEmpty()) {
                current.offUntil = this.clock.instant().plus(OFF);
            } else {
                keep(current, player, answer.get());
            }
            return answer;
        } catch (RuntimeException | LinkageError failure) {
            logOnce(current, failure);
            return Optional.empty();
        }
    }

    private void keep(@NotNull Memory current, @NotNull UUID player, @Nullable AppealCode code) {
        Instant now = this.clock.instant();
        current.answers.values().removeIf(kept -> !now.isBefore(kept.until()));
        current.answers.put(player, new Kept(code, now.plus(KEPT)));
    }

    /** An outage or a stop is expected, and the sync reports it. Anything else is a bug, which each join would log again. */
    private void logOnce(@NotNull Memory current, @NotNull Throwable failure) {
        if (failure instanceof ForumException || failure instanceof Outage || failure instanceof CancellationException
                || failure instanceof RejectedExecutionException || current.logged) {
            return;
        }
        current.logged = true;
        this.logger.log(Level.WARNING, "Could not look up an appeal code, so a ban screen was shown without one.", failure);
    }

    /** @param code null when there is nothing to show */
    private record Kept(@Nullable AppealCode code, @NotNull Instant until) {
    }

    /** What is known under the settings in force. */
    private static final class Memory {

        private final Map<UUID, Kept> answers = new ConcurrentHashMap<>();
        private volatile Instant offUntil = Instant.MIN;
        private volatile boolean logged;
    }
}
