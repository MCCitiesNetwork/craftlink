package com.minecraftcitiesnetwork.craftlink.forum;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;

/**
 * The forum's CraftLink API, as described in contract/v1. Every call blocks until the forum
 * answers, so it never runs on the server's main thread. A request that doesn't succeed throws a
 * {@link ForumException}; an interrupted one throws {@link java.util.concurrent.CancellationException},
 * because the plugin is stopping.
 */
public interface ForumApi {

    /** The most one request may take, from sending to the last byte of the reply. */
    Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);
    /** The most reports or jobs one batch request may carry, and one claim may return. */
    int BATCH_LIMIT = 50;

    @NotNull Handshake handshake();

    @NotNull LinkCodeOutcome requestLinkCode(@NotNull UUID player, @NotNull String name);

    /** Claims queued work for this server; the forum holds it for this server for the returned lease. */
    @NotNull ClaimedJobs claimJobs(int limit);

    /**
     * Reports players' LuckPerms groups and tracks, in one request when the forum takes batches. Each
     * player is taken or refused on its own. A whole-request failure is thrown.
     *
     * @param reports at most {@link #BATCH_LIMIT}
     * @return each report's result, in order
     */
    @NotNull List<GroupResult> reportGroups(@NotNull List<GroupReport> reports);

    /**
     * Reports this server's player counts for the forum's status widget.
     *
     * @param instance this run of the plugin, made when it starts, so the forum can tell servers sharing a key apart
     * @return whether another running server reports with this API key too
     */
    boolean reportStatus(@NotNull ServerStatus status, @NotNull UUID instance);

    /**
     * Reports jobs done, in one request when the forum takes batches. Jobs another server now holds
     * are left to it, since it will finish them.
     *
     * @param jobIds at most {@link #BATCH_LIMIT}
     */
    void complete(@NotNull List<Long> jobIds);

    /** Reports a job that could not be done. Succeeds too when another server now holds the job. */
    void fail(long jobId, @NotNull String reason);
}
