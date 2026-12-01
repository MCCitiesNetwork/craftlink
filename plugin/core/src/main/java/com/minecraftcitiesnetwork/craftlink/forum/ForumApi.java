package com.minecraftcitiesnetwork.craftlink.forum;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.jetbrains.annotations.NotNull;

/**
 * The forum's CraftLink API, as described in contract/v1. Every future fails with a
 * {@link ForumException} when the request does not succeed.
 */
public interface ForumApi {

    @NotNull CompletableFuture<Handshake> handshake();

    @NotNull CompletableFuture<LinkCodeOutcome> requestLinkCode(@NotNull UUID player, @NotNull String name);

    @NotNull CompletableFuture<ClaimedJobs> claimJobs(int limit);

    /** Reports a job done. Succeeds too when another server now holds the job, since it will finish it. */
    @NotNull CompletableFuture<Void> complete(long jobId);

    /** Reports a job that could not be done. Succeeds too when another server now holds the job. */
    @NotNull CompletableFuture<Void> fail(long jobId, @NotNull String reason);
}
