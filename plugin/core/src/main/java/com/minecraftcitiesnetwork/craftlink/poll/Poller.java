package com.minecraftcitiesnetwork.craftlink.poll;

import com.minecraftcitiesnetwork.craftlink.forum.ClaimedJobs;
import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.Handshake;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import com.minecraftcitiesnetwork.craftlink.job.JobDispatcher;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.logging.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Runs one sync cycle with the forum and keeps track of the connection. A cycle claims and runs jobs,
 * then the follow-up work (group reports, server status), all while connected. Any forum failure in
 * the cycle backs off; a rejected key stops cycles until the next handshake.
 *
 * <p>Everything here runs on the CraftLink thread, one call at a time: cycles, and the handshake a
 * reload asks for, are queued on that thread, so they can't overlap or race. The status is also read
 * from other threads, so its fields are volatile.
 */
public final class Poller {

    public static final int API_VERSION = 1;
    public static final int CLAIM_LIMIT = 20;
    /**
     * Jobs stop starting this long before their lease runs out: time for the work itself, then a
     * full request to report it, so the report lands while this server still holds the job.
     */
    public static final Duration LEASE_MARGIN = ForumApi.REQUEST_TIMEOUT.plusSeconds(5);

    private final ForumApi forum;
    private final JobDispatcher dispatcher;
    private final List<Runnable> followUps;
    private final Backoff backoff;
    private final Clock clock;
    private final Logger logger;

    private volatile ConnectionStatus.State state = ConnectionStatus.State.NOT_CONNECTED;
    private volatile @Nullable String serverName;
    private volatile @Nullable Instant lastSuccess;
    private volatile boolean stopping;

    /** @param followUps work run in order after the jobs of each connected cycle; a failure to reach the forum throws */
    public Poller(@NotNull ForumApi forum, @NotNull JobDispatcher dispatcher, @NotNull List<Runnable> followUps,
                  @NotNull Backoff backoff, @NotNull Clock clock, @NotNull Logger logger) {
        this.forum = forum;
        this.dispatcher = dispatcher;
        this.followUps = List.copyOf(followUps);
        this.backoff = backoff;
        this.clock = clock;
        this.logger = logger;
    }

    /**
     * Checks the key and the API version, and returns the resulting state. Also the way back from a
     * rejected key, after a reload.
     *
     * @throws ForumException when the forum can't be reached or answers wrongly
     */
    public @NotNull ConnectionStatus.State handshake() {
        Handshake handshake;
        try {
            handshake = this.forum.handshake();
        } catch (ForumException failure) {
            if (failure.kind() == ForumException.Kind.KEY_REJECTED) {
                rejectKey(failure);
                return this.state;
            }
            this.state = ConnectionStatus.State.NOT_CONNECTED;
            throw failure;
        }
        if (handshake.apiVersion() != API_VERSION) {
            this.state = ConnectionStatus.State.VERSION_MISMATCH;
            this.logger.severe("The forum uses CraftLink API version " + handshake.apiVersion()
                    + ", but this plugin needs version " + API_VERSION + ". Update the plugin or the add-on, "
                    + "then run /craftlink reload.");
            return this.state;
        }
        this.serverName = handshake.serverName();
        this.state = ConnectionStatus.State.CONNECTED;
        return this.state;
    }

    /**
     * Runs one cycle and returns how many seconds to wait before the next. A forum failure is handled
     * here; anything else (stopping, or a bug) is thrown to the caller.
     */
    public long pollOnce() {
        try {
            if (this.stopping || this.state.needsReload()) {
                return this.backoff.delaySeconds();
            }
            if (this.state == ConnectionStatus.State.NOT_CONNECTED && handshake() != ConnectionStatus.State.CONNECTED) {
                return this.backoff.delaySeconds();
            }
            int jobCount = cycle();
            recordSuccess();
            // A full batch means more work is likely waiting: poll again at once.
            return jobCount >= CLAIM_LIMIT ? 0 : this.backoff.delaySeconds();
        } catch (ForumException failure) {
            recordFailure(failure);
            return this.backoff.delaySeconds();
        }
    }

    /**
     * Asks the cycle in progress to stop between jobs, so a job whose work ran still reports back.
     * Safe from any thread; nothing after this starts a job or a follow-up.
     */
    public void stop() {
        this.stopping = true;
    }

    /**
     * New settings are in force: the next cycle starts with a handshake, and the backoff starts
     * afresh, since a failure under the old settings says nothing about the new ones. Call on the
     * CraftLink thread, between cycles.
     */
    public void reconnect() {
        this.state = ConnectionStatus.State.NOT_CONNECTED;
        this.backoff.recordSuccess();
    }

    public boolean stopping() {
        return this.stopping;
    }

    /**
     * Counts a cycle that failed in a way it shouldn't (a bug, or a class that no longer loads) as a
     * failure, so it backs off like an outage. Returns the delay before the next cycle.
     */
    public long recordUnexpectedFailure() {
        this.backoff.recordFailure();
        return this.backoff.delaySeconds();
    }

    public @NotNull ConnectionStatus.State state() {
        return this.state;
    }

    public @NotNull ConnectionStatus status() {
        return new ConnectionStatus(this.state, this.serverName, this.lastSuccess, this.backoff.delaySeconds(),
                this.backoff.backingOff());
    }

    /**
     * Claims and runs jobs one at a time, then runs the follow-ups. Returns the number of jobs. Jobs
     * left when the deadline passes are not started: the forum hands them out again when the lease
     * ends, without a request and without counting a failed attempt.
     */
    private int cycle() {
        // Read before the claim is sent, so the deadline errs early, never late.
        Instant claimedAt = this.clock.instant();
        ClaimedJobs claimed = this.forum.claimJobs(CLAIM_LIMIT);
        Instant deadline = claimedAt.plus(claimed.lease()).minus(LEASE_MARGIN);
        for (Job job : claimed.jobs()) {
            if (this.stopping) {
                break;
            }
            if (!this.clock.instant().isBefore(deadline)) {
                // Out of lease: leave the rest for later, but still send the group and status reports.
                break;
            }
            this.dispatcher.dispatch(job, deadline);
        }
        for (Runnable followUp : this.followUps) {
            if (this.stopping) {
                break;
            }
            followUp.run();
        }
        return claimed.jobs().size();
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
