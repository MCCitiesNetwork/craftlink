package com.minecraftcitiesnetwork.craftlink.forum;

import com.minecraftcitiesnetwork.craftlink.punishment.ActionAnswer;
import com.minecraftcitiesnetwork.craftlink.vote.VoteRecord;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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

    /**
     * Claims queued work for this server; the forum holds it for this server for the returned lease.
     *
     * @param types the job types to hand out. A forum without staff actions isn't told, and hands out none.
     */
    @NotNull ClaimedJobs claimJobs(int limit, @NotNull Set<String> types);

    /**
     * Reports players' LuckPerms groups and tracks, in one request when the forum takes batches. Each
     * player is taken or refused on its own. A whole-request failure is thrown.
     *
     * @param reports at most {@link #BATCH_LIMIT}
     * @return each report's result, in order
     */
    @NotNull List<GroupResult> reportGroups(@NotNull List<GroupReport> reports);

    /**
     * Reports this server's player counts for the forum's status widget, and which staff actions it can carry out.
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

    /** Gives the final answer to a staff action. Succeeds too when another server now holds the job. */
    void answer(long jobId, @NotNull ActionAnswer answer);

    /**
     * Asks what to show a banned player who may want to appeal.
     *
     * @param limit the most this may take, when shorter than {@link #REQUEST_TIMEOUT}
     * @return empty when the forum has appeals turned off, or is too old to have them
     */
    @NotNull Optional<AppealCode> requestAppealCode(@NotNull UUID player, @NotNull String name, @NotNull Duration limit);

    /**
     * Asks for the lease on a punishment source, or renews it. Sends nothing to a forum that takes no
     * punishments.
     *
     * @param instance this run of the plugin, as in {@link #reportStatus}
     * @param labels what this server recognises beyond the source's own types
     */
    @NotNull PunishmentLease leasePunishments(@NotNull String source, @NotNull UUID instance, @NotNull Set<String> labels);

    /** @param after the last ID of the previous page, or 0 */
    @NotNull OpenPunishmentPage openPunishments(@NotNull String source, long after);

    /**
     * Sends punishments, each taken or refused on its own. A whole-request failure is thrown.
     *
     * @param batch at most {@link #BATCH_LIMIT} punishments and as many removals, and not empty
     */
    @NotNull PunishmentReply reportPunishments(@NotNull String source, @NotNull UUID instance, @NotNull PunishmentBatch batch);

    /**
     * Sends votes, each taken or refused on its own. A vote sent again counts once. A whole-request
     * failure is thrown.
     *
     * @param votes at most {@link #BATCH_LIMIT}, and not empty
     * @return each vote's result, in order, or empty when the forum is too old to take votes
     */
    @NotNull Optional<List<VoteResult>> reportVotes(@NotNull List<VoteRecord> votes);
}
