package com.minecraftcitiesnetwork.craftlink.status;

import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.ServerStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.logging.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Sends this server's status when it changes, and at least every {@link #HEARTBEAT}, well inside the
 * forum widget's one-minute offline threshold. Each report carries this run's instance ID, and the
 * forum's reply says whether another server reports with the same API key; that is logged when it
 * starts and when it ends. Reports are sent from the CraftLink thread only; whether the key is shared
 * is read from any thread.
 */
public final class StatusReporter {

    public static final Duration HEARTBEAT = Duration.ofSeconds(30);

    private final ForumApi forum;
    private final Supplier<Optional<ServerStatus>> snapshot;
    private final Clock clock;
    private final UUID instance;
    private final Logger logger;
    private @Nullable ServerStatus lastSent;
    private @Nullable Instant lastSentAt;
    private volatile boolean sharedKey;

    /**
     * @param snapshot reads the current status, or empty when it can't right now (a busy main thread)
     * @param instance this run of the plugin; the same through a reload
     */
    public StatusReporter(@NotNull ForumApi forum, @NotNull Supplier<Optional<ServerStatus>> snapshot,
                          @NotNull Clock clock, @NotNull UUID instance, @NotNull Logger logger) {
        this.forum = forum;
        this.snapshot = snapshot;
        this.clock = clock;
        this.instance = instance;
        this.logger = logger;
    }

    /** Throws the forum's failure when the report can't be sent. */
    public void report() {
        ServerStatus status = this.snapshot.get().orElse(null);
        Instant now = this.clock.instant();
        if (status == null
                || status.equals(this.lastSent) && this.lastSentAt != null && now.isBefore(this.lastSentAt.plus(HEARTBEAT))) {
            return;
        }
        boolean shared = this.forum.reportStatus(status, this.instance);
        this.lastSent = status;
        this.lastSentAt = now;
        if (shared && !this.sharedKey) {
            this.logger.warning("Another game server reports to the forum with this server's API key. Give each "
                    + "server its own key: until then either one may run the other's jobs, such as on-link commands "
                    + "for a player on the other server.");
        } else if (!shared && this.sharedKey) {
            this.logger.info("No other server reports with this server's API key any more.");
        }
        this.sharedKey = shared;
    }

    /** Whether the forum's last reply said another server reports with this API key. */
    public boolean sharedKey() {
        return this.sharedKey;
    }

    /**
     * New settings are in force, perhaps with another key: forgets what the forum said, and reports
     * in the next cycle. Called on the CraftLink thread, between cycles.
     */
    public void forget() {
        this.lastSent = null;
        this.lastSentAt = null;
        this.sharedKey = false;
    }
}
