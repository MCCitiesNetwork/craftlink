package com.minecraftcitiesnetwork.craftlink.status;

import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.ServerStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Sends this server's status when it changes, and at least every {@link #HEARTBEAT}, well inside the
 * forum widget's one-minute offline threshold. Used from the poll thread only.
 */
public final class StatusReporter {

    public static final Duration HEARTBEAT = Duration.ofSeconds(30);

    private final ForumApi forum;
    private final Supplier<CompletableFuture<ServerStatus>> snapshot;
    private final Clock clock;
    private @Nullable ServerStatus lastSent;
    private @Nullable Instant lastSentAt;

    /** @param snapshot reads the current status; on a server, on the main thread */
    public StatusReporter(@NotNull ForumApi forum, @NotNull Supplier<CompletableFuture<ServerStatus>> snapshot,
                          @NotNull Clock clock) {
        this.forum = forum;
        this.snapshot = snapshot;
        this.clock = clock;
    }

    public @NotNull CompletableFuture<Void> report() {
        return this.snapshot.get().thenCompose(status -> {
            Instant now = this.clock.instant();
            if (status.equals(this.lastSent) && this.lastSentAt != null && now.isBefore(this.lastSentAt.plus(HEARTBEAT))) {
                return CompletableFuture.completedFuture(null);
            }
            return this.forum.reportStatus(status).thenRun(() -> {
                this.lastSent = status;
                this.lastSentAt = now;
            });
        });
    }
}
