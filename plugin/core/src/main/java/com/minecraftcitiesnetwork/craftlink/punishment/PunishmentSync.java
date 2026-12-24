package com.minecraftcitiesnetwork.craftlink.punishment;

import com.minecraftcitiesnetwork.craftlink.Outage;
import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.PunishmentBatch;
import com.minecraftcitiesnetwork.craftlink.forum.PunishmentLease;
import com.minecraftcitiesnetwork.craftlink.forum.PunishmentReply;
import com.minecraftcitiesnetwork.craftlink.forum.PunishmentResult;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Stream;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Sends punishments to the forum, a step each cycle. Every server sends what its own events report.
 * The one server holding the forum's lease also reads history from the forum's cursor, a page a cycle.
 *
 * <p>What waits to be sent is in the outbox, and leaves it only when the forum has answered for it,
 * so an outage of the forum or the source loses nothing. An outage is thrown; any other error from a
 * module stops the sync until a restart, because it would only happen again.
 *
 * <p>Everything here runs on the CraftLink thread, except {@link #status()}.
 */
public final class PunishmentSync {

    /** Failures to store a punishment, or to find who lifted it, before the sync goes on without. */
    static final int TRIES = 3;
    /** How old the active list may be when history is read. */
    private static final Duration ACTIVE_LIST_AGE = Duration.ofMinutes(1);
    /** Allows for start and end dates that are whole seconds from another server's clock. */
    private static final Duration CLOCK_MARGIN = Duration.ofMinutes(1);
    /** How many of a player's mutes are searched for a deportation. */
    private static final int RECENT_MUTES = 10;

    private final ForumApi forum;
    private final PunishmentRegistry registry;
    private final UUID instance;
    private final Clock clock;
    private final Logger logger;

    // What waits to be sent, by ID, oldest first.
    private final Map<Long, PunishmentRecord> outbox = new LinkedHashMap<>();
    // Taken from the registry; each leaves once its mute has been looked up, so an outage loses none.
    private final Deque<PunishmentRegistry.DeportationEvent> deportationEvents = new ArrayDeque<>();
    // Reported lifted by an event. Kept until a later active list has them after all: one given and lifted within
    // CLOCK_MARGIN would otherwise count as active again when it is read from history.
    private final Set<Long> reportedLifted = new HashSet<>();
    // By punishment ID: times in a row the forum couldn't store it, and times nobody knew the name of who lifted it.
    private final Map<Long, Integer> storeFailures = new HashMap<>();
    private final Map<Long, Integer> nameTries = new HashMap<>();
    // The active list as last read, and when. Less what an event has reported as lifted since.
    private Map<Long, PunishmentRecord> active = new LinkedHashMap<>();
    private @Nullable Instant activeReadAt;
    private boolean activeReadThisCycle;
    // The last run met an outage of the source.
    private boolean sourceDown;
    private boolean stopped;
    private boolean unsupportedLogged;
    // Written on the CraftLink thread, read by /craftlink status.
    private volatile PunishmentSyncStatus status = statusOf(PunishmentSyncStatus.State.WAITING);

    /** @param instance this run of the plugin, as in the status report; the same through a reload */
    public PunishmentSync(@NotNull ForumApi forum, @NotNull PunishmentRegistry registry, @NotNull UUID instance,
                          @NotNull Clock clock, @NotNull Logger logger) {
        this.forum = forum;
        this.registry = registry;
        this.instance = instance;
        this.clock = clock;
        this.logger = logger;
    }

    /** What a cycle works with, read once so that it can't change half-way. */
    private record Cycle(@NotNull PunishmentSource source, @Nullable PunishmentLabeller labeller,
                         @NotNull BooleanSupplier stopping) {

        boolean stop() {
            return this.stopping.getAsBoolean();
        }
    }

    /**
     * Runs one cycle. Throws a {@link ForumException} or {@link PunishmentSource.Unavailable}, keeping
     * what waits to be sent.
     *
     * @return whether more is waiting, so the next cycle can start soon
     */
    public boolean run(@NotNull BooleanSupplier stopping) {
        PunishmentSource source = this.registry.source();
        if (source == null || this.stopped) {
            this.registry.takeChanged();
            this.registry.takeDeportationEvents();
            if (!this.stopped) {
                this.status = statusOf(PunishmentSyncStatus.State.WAITING);
            }
            return false;
        }
        this.activeReadThisCycle = false;
        try {
            return sync(new Cycle(source, this.registry.labeller(), stopping));
        } catch (PunishmentSource.Unavailable outage) {
            this.sourceDown = true;
            throw outage;
        } catch (Outage | ForumException | CancellationException passedOn) {
            throw passedOn;
        } catch (RuntimeException | LinkageError unexpected) {
            this.stopped = true;
            this.status = statusOf(PunishmentSyncStatus.State.STOPPED);
            this.logger.log(Level.SEVERE, "Syncing punishments failed unexpectedly, so it has stopped until the server "
                    + "restarts. Everything else in CraftLink carries on.", unexpected);
            return false;
        }
    }

    /** New settings are in force: forgets what the forum said. On the CraftLink thread, between cycles. */
    public void forget() {
        this.unsupportedLogged = false;
        this.storeFailures.clear();
        if (!this.stopped) {
            this.status = statusOf(PunishmentSyncStatus.State.WAITING);
        }
    }

    /** Safe from any thread. */
    public @NotNull PunishmentSyncStatus status() {
        return this.registry.source() == null ? statusOf(PunishmentSyncStatus.State.NO_SOURCE) : this.status;
    }

    private boolean sync(@NotNull Cycle cycle) {
        if (cycle.stop()) {
            return false;
        }
        if (this.sourceDown) {
            // Until the source answers, the lease isn't renewed, so another server can take over.
            readActive(cycle);
            this.sourceDown = false;
        }
        takeEvents(cycle);
        if (cycle.stop()) {
            return false;
        }
        Set<String> labels = cycle.labeller() == null ? Set.of() : Set.of(cycle.labeller().label());
        return switch (this.forum.leasePunishments(cycle.source().id(), this.instance, labels)) {
            case PunishmentLease.Unsupported ignored -> unsupported();
            case PunishmentLease.Refused ignored -> {
                leaseLost();
                if (!cycle.stop()) {
                    sendOutbox(cycle);
                }
                yield !this.outbox.isEmpty();
            }
            case PunishmentLease.Granted lease -> syncAsHolder(cycle, lease);
        };
    }

    private boolean unsupported() {
        this.outbox.clear();
        this.status = statusOf(PunishmentSyncStatus.State.UNSUPPORTED);
        if (!this.unsupportedLogged) {
            this.unsupportedLogged = true;
            this.logger.info("The forum's CraftLink add-on is too old to take punishments. Update it, then run "
                    + "/craftlink reload.");
        }
        return false;
    }

    /** Another server holds the lease. */
    private void leaseLost() {
        this.status = statusOf(PunishmentSyncStatus.State.OTHER_SERVER);
    }

    private boolean syncAsHolder(@NotNull Cycle cycle, @NotNull PunishmentLease.Granted lease) {
        if (cycle.stop()) {
            return false;
        }
        if (!sendOutbox(cycle)) {
            return !this.outbox.isEmpty();
        }
        if (cycle.stop()) {
            return false;
        }
        if (this.activeReadAt == null || this.activeReadAt.plus(ACTIVE_LIST_AGE).isBefore(this.clock.instant())) {
            readActive(cycle);
        }
        HistoryPage page = cycle.source().historyAfter(lease.cursor(), ForumApi.BATCH_LIMIT);
        if (cycle.stop()) {
            return false;
        }
        // What waits in the outbox is newer than history, such as who lifted a punishment.
        List<PunishmentRecord> records = page.records().stream()
                .filter(record -> !this.outbox.containsKey(record.id()))
                .map(record -> lifted(record) ? record.asLifted(null, null, null) : record).toList();
        // The forum deletes what a full read didn't find, so everything found must have arrived first.
        boolean historyEnd = lease.fullRead() && page.end() && this.outbox.isEmpty();
        if (!send(cycle, ready(cycle, records), page.last(), historyEnd)) {
            return !this.outbox.isEmpty();
        }
        this.status = new PunishmentSyncStatus(PunishmentSyncStatus.State.SYNCING, this.clock.instant(), false);
        return !this.outbox.isEmpty() || !page.end();
    }

    // Events

    /** Puts what events reported in the outbox. */
    private void takeEvents(@NotNull Cycle cycle) {
        for (PunishmentRecord record : this.registry.takeChanged()) {
            if (record.lifted()) {
                reportedLifted(record.id());
            }
            queue(record);
        }
        this.deportationEvents.addAll(this.registry.takeDeportationEvents());
        while (!this.deportationEvents.isEmpty()) {
            resolve(cycle, this.deportationEvents.peek());
            this.deportationEvents.remove();
        }
    }

    /** Finds the mute a deportation event is about. When there is none, the regular sync brings what there is. */
    private void resolve(@NotNull Cycle cycle, @NotNull PunishmentRegistry.DeportationEvent event) {
        if (cycle.labeller() == null) {
            return;
        }
        List<PunishmentRecord> mutes = cycle.source().recentMutes(event.player(), RECENT_MUTES);
        switch (event) {
            case PunishmentRegistry.Deported ignored -> {
                if (!this.activeReadThisCycle) {
                    readActive(cycle);
                }
                newestDeportation(cycle, mutes.stream()).filter(record -> this.active.containsKey(record.id()))
                        .ifPresent(this::queue);
            }
            case PunishmentRegistry.Released release -> newestDeportation(cycle,
                    mutes.stream().filter(mute -> !mute.startedAt().isAfter(release.at()))).ifPresent(record -> {
                        reportedLifted(record.id());
                        queue(record.asLifted(release.at(), release.by(), null));
                    });
        }
    }

    private @NotNull Optional<PunishmentRecord> newestDeportation(@NotNull Cycle cycle, @NotNull Stream<PunishmentRecord> mutes) {
        return mutes.map(mute -> labelled(cycle, mute))
                .filter(record -> record.type() == PunishmentType.DEPORTATION).findFirst();
    }

    private void reportedLifted(long id) {
        this.reportedLifted.add(id);
        this.active.remove(id);
    }

    /** Puts a punishment in the outbox. Lifting is final, and only an event knows who did it, so that is never replaced. */
    private void queue(@NotNull PunishmentRecord record) {
        this.outbox.merge(record.id(), record, (waiting, newer) -> waiting.lifted()
                && newer.liftedBy() == null && newer.liftedByName() == null ? waiting : newer);
    }

    // Reading the source

    private void readActive(@NotNull Cycle cycle) {
        // Before the call, so the time errs early: what starts while the list is read isn't taken for lifted.
        Instant readAt = this.clock.instant();
        Map<Long, PunishmentRecord> read = new LinkedHashMap<>();
        cycle.source().active().forEach(record -> read.put(record.id(), record));
        this.active = read;
        this.activeReadAt = readAt;
        this.activeReadThisCycle = true;
        this.reportedLifted.removeAll(read.keySet());
    }

    /** Whether a punishment from history was lifted, going by the active list as last read. */
    private boolean lifted(@NotNull PunishmentRecord record) {
        if (record.type() == PunishmentType.KICK || this.active.containsKey(record.id())) {
            return false;
        }
        if (this.reportedLifted.contains(record.id())) {
            return true;
        }
        return this.activeReadAt != null && !record.startedAt().isAfter(this.activeReadAt.minus(CLOCK_MARGIN))
                && (record.endsAt() == null || !record.endsAt().isBefore(this.clock.instant().plus(CLOCK_MARGIN)));
    }

    /** The record as it should be shown. One labelled earlier stays as it is, since it is no longer a mute. */
    private @NotNull PunishmentRecord labelled(@NotNull Cycle cycle, @NotNull PunishmentRecord record) {
        return cycle.labeller() == null ? record
                : cycle.labeller().label(record, this.activeReadThisCycle && this.active.containsKey(record.id()));
    }

    /** The records as they are sent: labelled, and with the names that can be found. */
    private @NotNull List<PunishmentRecord> ready(@NotNull Cycle cycle, @NotNull Collection<PunishmentRecord> records) {
        List<PunishmentRecord> labelled = records.stream().map(record -> labelled(cycle, record)).toList();
        Set<UUID> unnamed = new HashSet<>();
        for (PunishmentRecord record : labelled) {
            addUnnamed(unnamed, record.player(), record.name());
            addUnnamed(unnamed, record.staff(), record.staffName());
            addUnnamed(unnamed, record.liftedBy(), record.liftedByName());
        }
        if (unnamed.isEmpty()) {
            return labelled;
        }
        Map<UUID, String> names = cycle.source().names(unnamed);
        return labelled.stream().map(record -> record.withNames(names)).toList();
    }

    private static void addUnnamed(@NotNull Set<UUID> unnamed, @Nullable UUID who, @Nullable String name) {
        if (who != null && name == null) {
            unnamed.add(who);
        }
    }

    // Sending

    /** Sends the first of the outbox. Returns false when the lease turned out to be lost. */
    private boolean sendOutbox(@NotNull Cycle cycle) {
        List<PunishmentRecord> first = this.outbox.values().stream().limit(ForumApi.BATCH_LIMIT).toList();
        return send(cycle, ready(cycle, first).stream().filter(record -> !waitsForName(record)).toList(), null, false);
    }

    /** Only the event names who lifted a punishment, so it is worth waiting a few cycles for a slow name. */
    private boolean waitsForName(@NotNull PunishmentRecord record) {
        return record.liftedBy() != null && record.liftedByName() == null
                && this.nameTries.merge(record.id(), 1, Integer::sum) < TRIES;
    }

    /**
     * Sends one batch, unless there is nothing in it, and acts on each result. Every batch goes through
     * here. Returns false when the lease turned out to be lost: nothing was stored, and nothing more may
     * be sent as its holder.
     */
    private boolean send(@NotNull Cycle cycle, @NotNull List<PunishmentRecord> records, @Nullable HistoryCursor cursor,
                         boolean historyEnd) {
        if (records.isEmpty() && cursor == null && !historyEnd) {
            return true;
        }
        PunishmentBatch batch = new PunishmentBatch(records, List.of(), cursor, historyEnd);
        switch (this.forum.reportPunishments(cycle.source().id(), this.instance, batch)) {
            case PunishmentReply.LeaseNotHeld ignored -> {
                leaseLost();
                return false;
            }
            case PunishmentReply.Results reply -> {
                for (int i = 0; i < records.size(); i++) {
                    settle(records.get(i), reply.results().get(i));
                }
                return true;
            }
        }
    }

    private void settle(@NotNull PunishmentRecord record, @NotNull PunishmentResult result) {
        long id = record.id();
        switch (result) {
            case PunishmentResult.Stored ignored -> done(id);
            case PunishmentResult.StoreFailed ignored -> {
                if (this.storeFailures.merge(id, 1, Integer::sum) < TRIES) {
                    // Also one read from history: the forum's cursor has passed it.
                    queue(record);
                    return;
                }
                done(id);
                this.logger.warning("The forum couldn't store punishment " + id + ". See the forum's error log.");
            }
            case PunishmentResult.Refused refused -> {
                done(id);
                this.logger.warning("The forum refused punishment " + id + ": " + refused.code() + ".");
            }
        }
    }

    /** The punishment no longer waits, whether it arrived or was given up on. */
    private void done(long id) {
        this.outbox.remove(id);
        this.storeFailures.remove(id);
        this.nameTries.remove(id);
    }

    private static @NotNull PunishmentSyncStatus statusOf(@NotNull PunishmentSyncStatus.State state) {
        return new PunishmentSyncStatus(state, null, false);
    }
}
