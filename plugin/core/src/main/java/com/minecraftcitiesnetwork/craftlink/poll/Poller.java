package com.minecraftcitiesnetwork.craftlink.poll;

import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.ForumFailures;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import com.minecraftcitiesnetwork.craftlink.job.JobDispatcher;
import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Asks the forum for work and keeps track of the connection. Polls must not overlap: the caller
 * schedules the next poll only after {@link #pollOnce()} completes, after the delay it returns.
 * The status is read from other threads, so the fields it reads are volatile.
 */
public final class Poller {

    public static final int API_VERSION = 1;
    public static final int CLAIM_LIMIT = 20;

    private final ForumApi forum;
    private final JobDispatcher dispatcher;
    private final Backoff backoff;
    private final Clock clock;
    private final Logger logger;

    private volatile ConnectionStatus.State state = ConnectionStatus.State.NOT_CONNECTED;
    private volatile @Nullable String serverName;
    private volatile @Nullable Instant lastSuccess;

    public Poller(@NotNull ForumApi forum, @NotNull JobDispatcher dispatcher, @NotNull Backoff backoff,
                  @NotNull Clock clock, @NotNull Logger logger) {
        this.forum = forum;
        this.dispatcher = dispatcher;
        this.backoff = backoff;
        this.clock = clock;
        this.logger = logger;
    }

    /** Checks the key and the API version. Also the way back from a rejected key, after a reload. */
    public @NotNull CompletableFuture<HandshakeResult> handshake() {
        return this.forum.handshake().handle((handshake, ex) -> {
            if (ex != null) {
                ForumException failure = ForumFailures.unwrap(ex);
                if (failure.kind() == ForumException.Kind.KEY_REJECTED) {
                    rejectKey(failure);
                    return new HandshakeResult.KeyRejected();
                }
                this.state = ConnectionStatus.State.NOT_CONNECTED;
                return new HandshakeResult.Unreachable(failure);
            }
            if (handshake.apiVersion() != API_VERSION) {
                this.state = ConnectionStatus.State.VERSION_MISMATCH;
                this.logger.severe("The forum uses CraftLink API version " + handshake.apiVersion()
                        + ", but this plugin needs version " + API_VERSION + ". Update the plugin or the add-on, "
                        + "then run /craftlink reload.");
                return new HandshakeResult.VersionMismatch(handshake.apiVersion());
            }
            this.state = ConnectionStatus.State.CONNECTED;
            this.serverName = handshake.serverName();
            return new HandshakeResult.Connected(handshake.serverName());
        });
    }

    /** Polls once and returns how many seconds to wait before the next poll. Never fails. */
    public @NotNull CompletableFuture<Long> pollOnce() {
        CompletableFuture<Void> work = switch (this.state) {
            case CONNECTED -> claimAndDispatch();
            case NOT_CONNECTED -> handshake().thenCompose(result -> switch (result) {
                case HandshakeResult.Connected connected -> claimAndDispatch();
                case HandshakeResult.Unreachable unreachable -> CompletableFuture.<Void>failedFuture(unreachable.cause());
                case HandshakeResult.KeyRejected rejected -> CompletableFuture.<Void>completedFuture(null);
                case HandshakeResult.VersionMismatch mismatch -> CompletableFuture.<Void>completedFuture(null);
            });
            case KEY_REJECTED, VERSION_MISMATCH -> CompletableFuture.completedFuture(null);
        };
        return work.handle((ignored, ex) -> {
            if (ex == null) {
                recordSuccess();
            } else {
                recordFailure(ForumFailures.unwrap(ex));
            }
            return this.backoff.delaySeconds();
        });
    }

    public @NotNull ConnectionStatus status() {
        return new ConnectionStatus(this.state, this.serverName, this.lastSuccess, this.backoff.delaySeconds(),
                this.backoff.backingOff());
    }

    private @NotNull CompletableFuture<Void> claimAndDispatch() {
        return this.forum.claimJobs(CLAIM_LIMIT).thenCompose(claimed -> {
            // One job at a time, in the order the forum queued them.
            CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
            for (Job job : claimed.jobs()) {
                chain = chain.thenCompose(ignored -> this.dispatcher.dispatch(job));
            }
            return chain;
        });
    }

    private void recordSuccess() {
        if (this.state != ConnectionStatus.State.CONNECTED) {
            return;
        }
        this.lastSuccess = this.clock.instant();
        if (this.backoff.recordSuccess()) {
            this.logger.info("The forum is reachable again.");
        }
    }

    private void recordFailure(@NotNull ForumException failure) {
        if (failure.kind() == ForumException.Kind.KEY_REJECTED) {
            rejectKey(failure);
            return;
        }
        if (this.backoff.recordFailure()) {
            this.logger.warning("Can't reach the forum: " + failure.getMessage()
                    + ". Retrying with a growing delay, up to 5 minutes.");
        }
    }

    private void rejectKey(@NotNull ForumException failure) {
        this.state = ConnectionStatus.State.KEY_REJECTED;
        this.logger.severe("The forum rejected the API key (" + failure.getMessage() + "). Check api-key in "
                + "config.yml and that the key has the craftlink:server scope, then run /craftlink reload.");
    }
}
