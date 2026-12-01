package com.minecraftcitiesnetwork.craftlink.forum;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The forum's CraftLink API, as described in contract/v1. Every future fails with a
 * {@link ForumException} when the request does not succeed.
 */
public interface ForumApi {

    @NotNull CompletableFuture<Handshake> handshake();

    @NotNull CompletableFuture<LinkCodeOutcome> requestLinkCode(@NotNull UUID player, @NotNull String name);

    /** Claims queued work for this server; the forum holds it for this server for a lease. */
    @NotNull CompletableFuture<List<Job>> claimJobs(int limit);

    /**
     * Reports a player's LuckPerms groups and tracks. A null name leaves the forum's stored name as it is.
     * Succeeds too when the player isn't linked: there is nothing for the forum to store.
     */
    @NotNull CompletableFuture<Void> reportGroups(@NotNull UUID player, @Nullable String name,
                                                @NotNull Set<String> groups, @NotNull Set<String> tracks);

    /** Reports this server's players and version for the forum's status widget. */
    @NotNull CompletableFuture<Void> reportStatus(@NotNull ServerStatus status);

    /** Reports a job done. Succeeds too when another server now holds the job, since it will finish it. */
    @NotNull CompletableFuture<Void> complete(long jobId);

    /** Reports a job that could not be done. Succeeds too when another server now holds the job. */
    @NotNull CompletableFuture<Void> fail(long jobId, @NotNull String reason);
}
