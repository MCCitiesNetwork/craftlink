package com.minecraftcitiesnetwork.craftlink.forum;

import java.time.Duration;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The forum's CraftLink API, as described in contract/v1. Every call blocks until the forum
 * answers, so it never runs on the server's main thread. A request that doesn't succeed throws a
 * {@link ForumException}; an interrupted one throws {@link java.util.concurrent.CancellationException},
 * because the plugin is stopping.
 */
public interface ForumApi {

    /** The most one request may take, from sending to the last byte of the reply. */
    Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);

    /**
     * What an interrupted wait becomes anywhere in the sync loop: the plugin is stopping. Keeps the
     * thread's interrupt flag set for the caller.
     */
    static @NotNull CancellationException stopping(@NotNull InterruptedException interrupted) {
        Thread.currentThread().interrupt();
        CancellationException stopping = new CancellationException("CraftLink is stopping");
        stopping.initCause(interrupted);
        return stopping;
    }

    @NotNull Handshake handshake();

    @NotNull LinkCodeOutcome requestLinkCode(@NotNull UUID player, @NotNull String name);

    /** Claims queued work for this server; the forum holds it for this server for the returned lease. */
    @NotNull ClaimedJobs claimJobs(int limit);

    /**
     * Reports a player's LuckPerms groups and tracks. A null name leaves the forum's stored name as it is.
     * Succeeds too when the player isn't linked: there is nothing for the forum to store.
     */
    void reportGroups(@NotNull UUID player, @Nullable String name, @NotNull Set<String> groups,
                      @NotNull Set<String> tracks);

    /** Reports this server's player counts for the forum's status widget. */
    void reportStatus(@NotNull ServerStatus status);

    /** Reports a job done. Succeeds too when another server now holds the job, since it will finish it. */
    void complete(long jobId);

    /** Reports a job that could not be done. Succeeds too when another server now holds the job. */
    void fail(long jobId, @NotNull String reason);
}
