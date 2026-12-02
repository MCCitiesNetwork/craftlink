package com.minecraftcitiesnetwork.craftlink.status;

import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.ServerStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.function.Supplier;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Sends this server's status when it changes, and at least every {@link #HEARTBEAT}, well inside the
 * forum widget's one-minute offline threshold. Used from the CraftLink thread only.
 */
public final class StatusReporter {

    public static final Duration HEARTBEAT = Duration.ofSeconds(30);

    private final ForumApi forum;
    private final Supplier<Optional<ServerStatus>> snapshot;
    private final Clock clock;
    private @Nullable ServerStatus lastSent;
    private @Nullable Instant lastSentAt;

    /** @param snapshot reads the current status, or empty when it can't right now (a busy main thread) */
    public StatusReporter(@NotNull ForumApi forum, @NotNull Supplier<Optional<ServerStatus>> snapshot,
                          @NotNull Clock clock) {
        this.forum = forum;
        this.snapshot = snapshot;
        this.clock = clock;
    }

    /** Throws the forum's failure when the report can't be sent. */
    public void report() {
        ServerStatus status = this.snapshot.get().orElse(null);
        Instant now = this.clock.instant();
        if (status == null
                || status.equals(this.lastSent) && this.lastSentAt != null && now.isBefore(this.lastSentAt.plus(HEARTBEAT))) {
            return;
        }
        this.forum.reportStatus(status);
        this.lastSent = status;
        this.lastSentAt = now;
    }
}
