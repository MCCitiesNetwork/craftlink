package com.minecraftcitiesnetwork.craftlink.poll;

import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.ForumFailures;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import com.minecraftcitiesnetwork.craftlink.job.JobDispatcher;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.logging.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Runs one sync cycle with the forum and keeps track of the connection. A cycle claims and runs jobs,
 * then the follow-up work (group reports, server status), all while connected. Any forum failure in
 * the cycle backs off; a rejected key stops cycles until the next handshake.
 *
 * <p>Cycles must not overlap: the caller schedules the next one only after {@link #pollOnce()}
 * completes, after the delay it returns. The status is read from other threads, so its fields are volatile.
 */
public final class Poller {

    public static final int API_VERSION = 1;
    public static final int CLAIM_LIMIT = 20;

    private final ForumApi forum;
    private final JobDispatcher dispatcher;
    private final List<Supplier<CompletableFuture<Void>>> followUps;
    private final Backoff backoff;
    private final Clock clock;
    private final Logger logger;

    private volatile ConnectionStatus.State state = ConnectionStatus.State.NOT_CONNECTED;
    private volatile @Nullable String serverName;
    private volatile @Nullable Instant lastSuccess;

    /** @param followUps work run in order after the jobs of each connected cycle */
    public Poller(@NotNull ForumApi forum, @NotNull JobDispatcher dispatcher,
                  @NotNull List<Supplier<CompletableFuture<Void>>> followUps, @NotNull Backoff backoff,
                  @NotNull Clock clock, @NotNull Logger logger) {
        this.forum = forum;
        this.dispatcher = dispatcher;
        this.followUps = List.copyOf(followUps);
        this.backoff = backoff;
        this.clock = clock;
        this.logger = logger;
    }

    /**
     * Checks the key and the API version, and returns the resulting state. Fails when the handshake
     * fails for any reason but a rejected key. Also the way back from a rejected key, after a reload.
     */
    public @NotNull CompletableFuture<ConnectionStatus.State> handshake() {
        return this.forum.handshake().handle((handshake, ex) -> {
            if (ex != null) {
                ForumException failure = ForumFailures.unwrap(ex);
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
        });
    }

    /** Runs one cycle and returns how many seconds to wait before the next. Never fails. */
    public @NotNull CompletableFuture<Long> pollOnce() {
        CompletableFuture<Integer> claimed = switch (this.state) {
            case CONNECTED -> cycle();
            case NOT_CONNECTED -> handshake().thenCompose(result -> result == ConnectionStatus.State.CONNECTED
                    ? cycle()
                    : CompletableFuture.completedFuture(0));
            case KEY_REJECTED, VERSION_MISMATCH -> CompletableFuture.completedFuture(0);
        };
        return claimed.handle((jobCount, ex) -> {
            if (ex != null) {
                recordFailure(ForumFailures.unwrap(ex));
                return this.backoff.delaySeconds();
            }
            recordSuccess();
            // A full batch means more work is likely waiting: poll again at once.
            return jobCount >= CLAIM_LIMIT ? 0L : this.backoff.delaySeconds();
        });
    }

    public @NotNull ConnectionStatus.State state() {
        return this.state;
    }

    public @NotNull ConnectionStatus status() {
        return new ConnectionStatus(this.state, this.serverName, this.lastSuccess, this.backoff.delaySeconds(),
                this.backoff.backingOff());
    }

    /** Claims and runs jobs one at a time, then runs the follow-ups. Completes with the number of jobs. */
    private @NotNull CompletableFuture<Integer> cycle() {
        return this.forum.claimJobs(CLAIM_LIMIT).thenCompose(jobs -> {
            CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
            for (Job job : jobs) {
                chain = chain.thenCompose(ignored -> this.dispatcher.dispatch(job));
            }
            for (Supplier<CompletableFuture<Void>> followUp : this.followUps) {
                chain = chain.thenCompose(ignored -> followUp.get());
            }
            return chain.thenApply(ignored -> jobs.size());
        });
    }

    private void recordSuccess() {
        if (this.state != ConnectionStatus.State.CONNECTED) {
            return;
        }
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
