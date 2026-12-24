package com.minecraftcitiesnetwork.craftlink.poll;

import com.minecraftcitiesnetwork.craftlink.Outage;
import com.minecraftcitiesnetwork.craftlink.forum.ClaimedJobs;
import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.Handshake;
import com.minecraftcitiesnetwork.craftlink.job.JobDispatcher;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.logging.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Runs one sync cycle with the forum and keeps track of the connection. A cycle claims and runs jobs,
 * then the follow-up work (group reports, server status), all while connected. Any forum failure in
 * the cycle backs off; a rejected key stops cycles until a reload. An {@link Outage} elsewhere, such
 * as the permission plugin's storage, doesn't back off, because the forum still works and the
 * server's status report must keep arriving: the cycle starts no more jobs, and the follow-ups still
 * run.
 *
 * <p>Everything here runs on the CraftLink thread, one call at a time: {@link PollLoop} queues the
 * cycles and a reload's reconnect on that thread, so they can't overlap or race. The status is also read
 * from other threads, so its fields are volatile.
 */
public final class Poller {

    private static final int API_VERSION = 1;
    public static final int CLAIM_LIMIT = ForumApi.BATCH_LIMIT;
    /**
     * The claim limit on a forum without batch calls, which costs a request per job: what it was before
     * batches, so an old forum sees no bigger bursts than it did.
     */
    public static final int CLAIM_LIMIT_WITHOUT_BATCH = 20;
    /**
     * The wait before the next cycle when more work is likely waiting: short, so a backlog drains
     * quickly, but not none, so a long backlog stays under the rate limits often found in front of a
     * forum (about three requests a cycle).
     */
    public static final long BATCH_PAUSE_SECONDS = 2;
    /**
     * Jobs stop starting this long before their lease runs out: time for the work itself, then a
     * full request to report it, so the report lands while this server still holds the job.
     */
    public static final Duration LEASE_MARGIN = ForumApi.REQUEST_TIMEOUT.plusSeconds(5);
    /** The job types every version of this plugin takes. */
    private static final List<String> LINK_JOBS = List.of("linked", "unlinked", "resync");
    static final String REPORTS_NOT_LANDING = "job reports aren't getting through to the forum";

    private final ForumApi forum;
    private final JobDispatcher dispatcher;
    private final List<FollowUp> followUps;
    private final Backoff backoff;
    private final Supplier<Set<String>> actions;
    private final Clock clock;
    private final Logger logger;

    private volatile ConnectionStatus.State state = ConnectionStatus.State.NOT_CONNECTED;
    private volatile @Nullable String serverName;
    private volatile @Nullable Instant lastSuccess;
    private volatile boolean stopping;
    // Set from the handshake. Only used on the CraftLink thread.
    private int claimLimit = CLAIM_LIMIT;
    private boolean forumHasActions;
    // What holds sync up right now, or null. Written on the CraftLink thread, read by /craftlink status.
    private volatile @Nullable String heldUpBy;

    /**
     * @param followUps work run in order after the jobs of each connected cycle; a failure to reach the forum throws
     * @param actions the staff actions this server can carry out, as in {@code PunishmentRegistry.actions()}; read for each claim
     */
    public Poller(@NotNull ForumApi forum, @NotNull JobDispatcher dispatcher, @NotNull List<FollowUp> followUps,
                  @NotNull Backoff backoff, @NotNull Supplier<Set<String>> actions, @NotNull Clock clock, @NotNull Logger logger) {
        this.forum = forum;
        this.dispatcher = dispatcher;
        this.followUps = List.copyOf(followUps);
        this.backoff = backoff;
        this.actions = actions;
        this.clock = clock;
        this.logger = logger;
    }

    /**
     * Checks the key and the API version. Returns whether the cycle can go on. A failure to reach the
     * forum, or a rejected key, is thrown and handled by {@link #pollOnce()} like any other.
     */
    private boolean connect() {
        Handshake handshake = this.forum.handshake();
        if (handshake.apiVersion() != API_VERSION) {
            this.state = ConnectionStatus.State.VERSION_MISMATCH;
            this.logger.severe("The forum uses CraftLink API version " + handshake.apiVersion()
                    + ", but this plugin needs version " + API_VERSION + ". Update the plugin or the add-on, "
                    + "then run /craftlink reload.");
            return false;
        }
        this.serverName = handshake.serverName();
        this.claimLimit = handshake.batch() ? CLAIM_LIMIT : CLAIM_LIMIT_WITHOUT_BATCH;
        this.forumHasActions = handshake.actions();
        this.state = ConnectionStatus.State.CONNECTED;
        return true;
    }

    /**
     * Runs one cycle and returns how many seconds to wait before the next. A forum failure is handled
     * here; anything else (stopping, or a bug) is thrown to the caller.
     */
    long pollOnce() {
        try {
            if (this.stopping || this.state.needsReload()) {
                return this.backoff.delaySeconds();
            }
            if (this.state == ConnectionStatus.State.NOT_CONNECTED && !connect()) {
                return this.backoff.delaySeconds();
            }
            boolean moreWaiting = cycle();
            recordSuccess();
            return moreWaiting ? BATCH_PAUSE_SECONDS : this.backoff.delaySeconds();
        } catch (ForumException failure) {
            // Whatever held sync up can't be checked until the forum answers, so it isn't shown meanwhile.
            this.heldUpBy = null;
            recordFailure(failure);
            // A rate limiter that says how long to wait is believed, up to the longest backoff.
            long asked = failure.retryAfter() == null ? 0 : Math.min(failure.retryAfter().toSeconds(), Backoff.MAX_SECONDS);
            return Math.max(this.backoff.delaySeconds(), asked);
        }
    }

    /**
     * Asks the cycle in progress to stop between jobs, so a job whose work ran still reports back.
     * Safe from any thread; nothing after this starts a job or a follow-up, and a follow-up already
     * running sees it through the check it was given.
     */
    public void stop() {
        this.stopping = true;
    }

    /**
     * New settings are in force: the next cycle starts with a handshake, and the backoff starts
     * afresh, since a failure under the old settings says nothing about the new ones. Called by
     * {@link PollLoop#reconnect(Runnable)} on the CraftLink thread, between cycles.
     */
    void reconnect() {
        this.state = ConnectionStatus.State.NOT_CONNECTED;
        this.heldUpBy = null;
        this.backoff.recordSuccess();
    }

    boolean stopping() {
        return this.stopping;
    }

    /**
     * Counts a cycle that failed in a way it shouldn't (a bug, or a class that no longer loads) as a
     * failure, so it backs off like an outage. Returns the delay before the next cycle.
     */
    long recordUnexpectedFailure() {
        this.heldUpBy = null;
        this.backoff.recordFailure();
        return this.backoff.delaySeconds();
    }

    public @NotNull ConnectionStatus.State state() {
        return this.state;
    }

    public @NotNull ConnectionStatus status() {
        return new ConnectionStatus(this.state, this.serverName, this.lastSuccess, this.backoff.delaySeconds(),
                this.backoff.backingOff(), this.heldUpBy);
    }

    /**
     * Sends some of the reports owed from earlier cycles, then claims and runs jobs, then runs the
     * follow-ups. While a full batch of reports is still owed, nothing is claimed: more jobs whose
     * reports can't land would only add to them.
     *
     * @return whether more is likely waiting, so the next cycle can start soon: the batch of jobs was
     *         full and none met an outage (a batch an outage stopped is still held, so claiming again
     *         at once would only loop), or a follow-up has more to do
     */
    private boolean cycle() {
        // First, so a job whose work ran here is reported before it can be claimed again.
        this.dispatcher.sendOwedReports(this.claimLimit);
        boolean claiming = this.dispatcher.owedCount() < this.claimLimit;
        String heldUp = claiming ? null : REPORTS_NOT_LANDING;
        boolean moreWaiting = false;
        try {
            moreWaiting = claiming && claimAndRun();
        } catch (Outage met) {
            heldUp = met.getMessage();
        }
        for (FollowUp followUp : this.followUps) {
            if (this.stopping) {
                break;
            }
            try {
                moreWaiting |= followUp.run(this::stopping);
            } catch (Outage met) {
                heldUp = met.getMessage();
            }
        }
        recordHeldUp(heldUp);
        return moreWaiting;
    }

    /**
     * Claims jobs and runs them through the dispatcher. Jobs left when the deadline passes are not started: the
     * forum hands them out again when the lease ends, without a request and without counting a failed
     * attempt. So are the jobs left after one meets an {@link Outage}, which is thrown, since they would
     * likely meet it too. A lease too short to leave any time for work is a bad response, so it is
     * logged rather than skipping every job in silence.
     *
     * @return whether the batch was full and none met an outage
     */
    private boolean claimAndRun() {
        // Read before the claim is sent, so the deadline errs early, never late.
        Instant claimedAt = this.clock.instant();
        ClaimedJobs claimed = this.forum.claimJobs(this.claimLimit, jobTypes());
        if (claimed.lease().compareTo(LEASE_MARGIN) <= 0) {
            throw new ForumException(ForumException.Kind.BAD_RESPONSE, "The forum holds jobs for "
                    + claimed.lease().toSeconds() + " seconds, which leaves no time to run them. It must be over "
                    + LEASE_MARGIN.toSeconds() + " seconds");
        }
        Instant deadline = claimedAt.plus(claimed.lease()).minus(LEASE_MARGIN);
        // Stopping, or out of lease: the rest are left for later, but the group and status reports still go out.
        // A staff action can wait on other plugins for about 35 seconds, and the status report waits for it.
        Instant slowDeadline = claimedAt.plus(Duration.between(claimedAt, deadline).dividedBy(3));
        this.dispatcher.run(claimed.jobs(), deadline, () -> mayStart(deadline), () -> mayStart(slowDeadline));
        return claimed.jobs().size() >= this.claimLimit;
    }

    private boolean mayStart(@NotNull Instant deadline) {
        return !this.stopping && this.clock.instant().isBefore(deadline);
    }

    private @NotNull Set<String> jobTypes() {
        Set<String> types = new LinkedHashSet<>(LINK_JOBS);
        if (this.forumHasActions) {
            this.actions.get().forEach(action -> types.add(action + "_action"));
        }
        return types;
    }

    /** Keeps what holds sync up for the status, and logs when it starts once and when it ends once. */
    private void recordHeldUp(@Nullable String reason) {
        if (reason != null && this.heldUpBy == null) {
            this.logger.warning("Sync is held up: " + reason + ". What waits is tried again each sync.");
        } else if (reason == null && this.heldUpBy != null) {
            this.logger.info("Sync is no longer held up.");
        }
        this.heldUpBy = reason;
    }

    /** Work run after the jobs of a connected cycle. */
    @FunctionalInterface
    public interface FollowUp {

        /**
         * @param stopping whether CraftLink is stopping, so long work can end early
         * @return whether more work is waiting, so the next cycle can start soon
         */
        boolean run(@NotNull BooleanSupplier stopping);
    }

    private void recordSuccess() {
        this.lastSuccess = this.clock.instant();
        if (this.backoff.recordSuccess()) {
            this.logger.info("Sync with the forum works again.");
        }
    }

    private void recordFailure(@NotNull ForumException failure) {
        if (failure.kind() == ForumException.Kind.KEY_REJECTED) {
            rejectKey(failure);
            return;
        }
        if (this.backoff.recordFailure()) {
            this.logger.warning("Sync with the forum failed: " + failure.getMessage() + ". Retrying with a growing "
                    + "delay, up to " + Backoff.MAX_SECONDS + " seconds.");
        }
    }

    private void rejectKey(@NotNull ForumException failure) {
        this.state = ConnectionStatus.State.KEY_REJECTED;
        this.logger.severe("The forum rejected the API key (" + failure.getMessage() + "). Check api-key in "
                + "config.yml and that the key has the craftlink:server scope, then run /craftlink reload.");
    }
}
