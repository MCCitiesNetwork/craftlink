package com.minecraftcitiesnetwork.craftlink.punishment;

import com.minecraftcitiesnetwork.craftlink.Outage;
import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.OpenPunishmentPage;
import com.minecraftcitiesnetwork.craftlink.forum.PunishmentBatch;
import com.minecraftcitiesnetwork.craftlink.forum.PunishmentLease;
import com.minecraftcitiesnetwork.craftlink.forum.PunishmentReply;
import com.minecraftcitiesnetwork.craftlink.forum.PunishmentResult;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Sends punishments to the forum, a step each cycle. Every server sends what its own events report.
 * The one server holding the forum's lease also reads history from the forum's cursor, a page a cycle.
 * Once that has caught up, it compares the active punishments with the ones the forum holds as open,
 * every {@link #CHECK_EVERY}, to find what no event reported.
 *
 * <p>What waits to be sent is in the outbox, and leaves it only when the forum has answered for it,
 * so an outage of the forum or the source loses nothing. An outage is thrown. An error the forum has
 * only here waits a minute, so that it holds up nothing else in CraftLink. Any other error from a module
 * stops the sync until a restart, because it would only happen again.
 *
 * <p>Everything here runs on the CraftLink thread, except {@link #status()}.
 */
public final class PunishmentSync {

    /** This many open punishments gone from history, and over half, are not removed: the database is probably the wrong one. */
    static final int PROTECT_FROM = 20;
    static final Duration CHECK_EVERY = Duration.ofMinutes(1);
    /** How long the forum's open list is used before it is fetched again, since other servers may add to it. */
    static final Duration REFETCH_EVERY = Duration.ofMinutes(10);
    /** How long to wait after an error from a forum that can be reached. Less than its lease lasts. */
    static final Duration RETRY_AFTER = Duration.ofMinutes(1);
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
    // The rest is for the lease holder. The working copy: what the forum holds as open, by ID, and when it was
    // fetched. Null when not known. It changes only when the forum has answered.
    private @Nullable Map<Long, OpenPunishment> open;
    private @Nullable Instant openFetchedAt;
    private @Nullable Instant lastCheck;
    // Gone from history, and not yet removed from the forum.
    private final Set<Long> removals = new LinkedHashSet<>();
    private boolean removalsHeld;
    // While removals are held: looked up before, and gone.
    private final Set<Long> knownGone = new HashSet<>();
    // What the check leaves alone: refused until a restart, and given up on until the open list is fetched again.
    private final Set<Long> refused = new HashSet<>();
    private final Set<Long> givenUp = new HashSet<>();
    // Given up on and logged, until the forum has answered for them. A full read doesn't end before that.
    private final Map<Long, PunishmentRecord> unstored = new LinkedHashMap<>();
    // Whether this server began the full read itself. The last holder can't tell the next what it gave up on.
    private boolean readFromStart;
    // The last run met an outage of the source.
    private boolean sourceDown;
    private boolean stopped;
    private boolean unsupportedLogged;
    // After an error from a forum that can be reached: when to try again. Null once a cycle has gone well.
    private @Nullable Instant retryAt;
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
        if (this.retryAt != null && this.clock.instant().isBefore(this.retryAt)) {
            // What events report meanwhile waits in the registry.
            return false;
        }
        this.activeReadThisCycle = false;
        try {
            boolean more = sync(new Cycle(source, this.registry.labeller(), stopping));
            this.retryAt = null;
            return more;
        } catch (PunishmentSource.Unavailable outage) {
            this.sourceDown = true;
            // Another server may take the lease over meanwhile.
            forgetOpen();
            this.status = statusOf(PunishmentSyncStatus.State.WAITING);
            throw outage;
        } catch (ForumException failure) {
            // The forum may have stored what was sent.
            forgetOpen();
            if (ForumException.isOutage(failure)) {
                throw failure;
            }
            forumFailed(failure);
            return false;
        } catch (Outage | CancellationException passedOn) {
            throw passedOn;
        } catch (RuntimeException | LinkageError unexpected) {
            this.stopped = true;
            this.status = statusOf(PunishmentSyncStatus.State.STOPPED);
            this.logger.log(Level.SEVERE, "Syncing punishments failed unexpectedly, so it has stopped until the server "
                    + "restarts. Everything else in CraftLink carries on.", unexpected);
            return false;
        }
    }

    /** The forum can be reached but failed. Linking, groups and the server status may work, so they carry on. */
    private void forumFailed(@NotNull ForumException failure) {
        if (this.retryAt == null) {
            this.logger.warning("Syncing punishments failed: " + failure.getMessage() + ". Trying again every minute.");
        }
        this.retryAt = this.clock.instant().plus(RETRY_AFTER);
        this.status = statusOf(PunishmentSyncStatus.State.FORUM_ERROR);
    }

    /** New settings are in force: forgets what the forum said. On the CraftLink thread, between cycles. */
    public void forget() {
        this.unsupportedLogged = false;
        this.retryAt = null;
        this.storeFailures.clear();
        forgetHolding();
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
        forgetHolding();
        this.status = statusOf(PunishmentSyncStatus.State.OTHER_SERVER);
    }

    /** Forgets everything only the lease holder keeps. */
    private void forgetHolding() {
        forgetOpen();
        this.lastCheck = null;
        this.removalsHeld = false;
        this.knownGone.clear();
        this.readFromStart = false;
    }

    /** The working copy may no longer match the forum, so the next check fetches it again. */
    private void forgetOpen() {
        this.open = null;
        this.openFetchedAt = null;
        this.removals.clear();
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
        HistoryCursor from = lease.fullRead() && !this.readFromStart ? null : lease.cursor();
        HistoryPage page = cycle.source().historyAfter(from, ForumApi.BATCH_LIMIT);
        if (cycle.stop()) {
            return false;
        }
        if (page.records().stream().anyMatch(record -> this.outbox.containsKey(record.id()))) {
            // Were the cursor to pass a punishment that still waits, a restart would lose it. It waits a few tries at most.
            return true;
        }
        List<PunishmentRecord> records = page.records().stream()
                .filter(record -> !this.givenUp.contains(record.id())).map(this::fromHistory).toList();
        // The forum deletes what a full read didn't find, so everything found must have arrived first.
        boolean historyEnd = lease.fullRead() && page.end() && this.outbox.isEmpty() && this.unstored.isEmpty();
        if (!send(cycle, ready(cycle, records), page.last(), historyEnd)) {
            return !this.outbox.isEmpty();
        }
        // The forum's cursor stays where it was when one of them failed to store. Then this page is read again.
        if (from == null && records.stream().noneMatch(record -> this.outbox.containsKey(record.id()))) {
            this.readFromStart = true;
        }
        boolean checkDue = this.lastCheck == null || !this.clock.instant().isBefore(this.lastCheck.plus(CHECK_EVERY));
        // Not while something still waits, or a punishment that just failed would use up its tries at once.
        if (page.end() && checkDue && this.outbox.isEmpty() && !cycle.stop()) {
            check(cycle);
            if (!cycle.stop() && !sendOutbox(cycle)) {
                return !this.outbox.isEmpty();
            }
        }
        this.status = new PunishmentSyncStatus(PunishmentSyncStatus.State.SYNCING, this.clock.instant(), this.removalsHeld);
        return !this.outbox.isEmpty() || !this.removals.isEmpty() || !page.end();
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
                mutes.stream().map(mute -> labelled(cycle, mute))
                        .filter(record -> record.type() == PunishmentType.DEPORTATION).findFirst()
                        .filter(record -> this.active.containsKey(record.id()))
                        .ifPresent(this::queue);
            }
            // Only the newest that could still run, and only with this deportation's reason and end. Otherwise its
            // mute can't be told, and an older one must not get the release.
            case PunishmentRegistry.Released release -> mutes.stream()
                    .filter(mute -> !mute.startedAt().isAfter(release.at()))
                    .filter(mute -> mute.endsAt() == null || mute.endsAt().isAfter(release.at()))
                    .findFirst().map(mute -> labelled(cycle, mute))
                    .filter(record -> record.type() == PunishmentType.DEPORTATION && record.reason().equals(release.reason())
                            && closeEnd(record.endsAt(), release.endsAt())).ifPresent(record -> {
                        reportedLifted(record.id());
                        queue(record.asLifted(release.at(), release.by(), null));
                    });
        }
    }

    private static boolean closeEnd(@Nullable Instant one, @Nullable Instant other) {
        return one == null || other == null ? one == other
                : Duration.between(one, other).abs().compareTo(Duration.ofSeconds(2)) <= 0;
    }

    private void reportedLifted(long id) {
        this.reportedLifted.add(id);
        this.active.remove(id);
    }

    /** Puts a punishment in the outbox. Lifting is final, and only an event knows who did it, so that is never replaced. */
    private void queue(@NotNull PunishmentRecord record) {
        this.outbox.merge(record.id(), record, PunishmentSync::better);
    }

    private static @NotNull PunishmentRecord better(@NotNull PunishmentRecord waiting, @NotNull PunishmentRecord newer) {
        return waiting.lifted() && newer.liftedBy() == null && newer.liftedByName() == null ? waiting : newer;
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

    private @NotNull PunishmentRecord fromHistory(@NotNull PunishmentRecord record) {
        return lifted(record) ? record.asLifted(null, null, null) : record;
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

    // The minute check

    /** Compares the active punishments with the ones the forum holds as open. Differences go to the outbox and the removals. */
    private void check(@NotNull Cycle cycle) {
        // After the history page, so that what was just sent from it is on the list.
        readActive(cycle);
        Map<Long, OpenPunishment> known = openOnForum(cycle);
        if (known == null) {
            return;
        }
        Instant now = this.clock.instant();
        known.values().removeIf(punishment -> punishment.endsAt() != null && !punishment.endsAt().isAfter(now));
        this.active.values().forEach(record -> queueIfDifferent(cycle, record, known.get(record.id())));
        if (checkMissing(cycle, known)) {
            this.lastCheck = now;
        }
    }

    /** The working copy, fetched when there is none or it is old; null when CraftLink is stopping. */
    private @Nullable Map<Long, OpenPunishment> openOnForum(@NotNull Cycle cycle) {
        if (this.open != null && this.openFetchedAt != null
                && this.clock.instant().isBefore(this.openFetchedAt.plus(REFETCH_EVERY))) {
            return this.open;
        }
        Instant fetchedAt = this.clock.instant();
        Map<Long, OpenPunishment> fetched = new LinkedHashMap<>();
        OpenPunishmentPage page;
        long after = 0;
        do {
            if (cycle.stop()) {
                return null;
            }
            page = this.forum.openPunishments(cycle.source().id(), after);
            for (OpenPunishment punishment : page.punishments()) {
                fetched.put(punishment.id(), punishment);
                after = punishment.id();
            }
        } while (page.more() && !page.punishments().isEmpty());
        this.open = fetched;
        this.openFetchedAt = fetchedAt;
        this.givenUp.clear();
        retryUnstored(cycle);
        return fetched;
    }

    /** Queues what was given up on again, or forgets it when it is no longer in history. */
    private void retryUnstored(@NotNull Cycle cycle) {
        if (this.unstored.isEmpty()) {
            return;
        }
        Map<Long, PunishmentRecord> found = find(cycle, List.copyOf(this.unstored.keySet()));
        if (!cycle.stop()) {
            this.unstored.keySet().retainAll(found.keySet());
        }
        found.values().forEach(record -> {
            // First as it was given up on: only that may name who lifted it.
            queue(this.unstored.getOrDefault(record.id(), record));
            queue(labelled(cycle, fromHistory(record)));
        });
    }

    /** Looks punishments up a batch at a time. When CraftLink is stopping, some may be left out. */
    private static @NotNull Map<Long, PunishmentRecord> find(@NotNull Cycle cycle, @NotNull List<Long> ids) {
        Map<Long, PunishmentRecord> found = new HashMap<>();
        for (int from = 0; from < ids.size() && !cycle.stop(); from += ForumApi.BATCH_LIMIT) {
            found.putAll(cycle.source().find(ids.subList(from, Math.min(from + ForumApi.BATCH_LIMIT, ids.size()))));
        }
        return found;
    }

    /**
     * Looks up what is open on the forum but no longer active: lifted when it is still in history, else
     * a removal, unless so many are gone that the source can't be trusted.
     *
     * @return false when CraftLink is stopping, so nothing was decided
     */
    private boolean checkMissing(@NotNull Cycle cycle, @NotNull Map<Long, OpenPunishment> known) {
        List<Long> missing = known.keySet().stream().filter(id -> !this.active.containsKey(id)).toList();
        Map<Long, PunishmentRecord> found = find(cycle, missing.stream().filter(id -> !this.knownGone.contains(id)).toList());
        // Of those already known to be gone, a few show whether they have come back.
        List<Long> goneBefore = missing.stream().filter(this.knownGone::contains).toList();
        int few = Math.min(ForumApi.BATCH_LIMIT, goneBefore.size());
        Map<Long, PunishmentRecord> back = find(cycle, goneBefore.subList(0, few));
        if (!back.isEmpty()) {
            found.putAll(back);
            found.putAll(find(cycle, goneBefore.subList(few, goneBefore.size())));
        }
        if (cycle.stop()) {
            return false;
        }
        found.values().forEach(record -> queueIfDifferent(cycle, fromHistory(record), known.get(record.id())));
        List<Long> gone = missing.stream().filter(id -> !found.containsKey(id)).toList();
        boolean hold = tooMany(gone.size(), known.size());
        if (hold && !this.removalsHeld) {
            this.logger.warning(gone.size() + " of the " + known.size() + " punishments open on the forum are missing "
                    + "from the punishment plugin's database, so none were removed from the forum. Check that this "
                    + "server uses the right database.");
        }
        this.removalsHeld = hold;
        this.removals.clear();
        this.knownGone.clear();
        (hold ? this.knownGone : this.removals).addAll(gone);
        return true;
    }

    private static boolean tooMany(int gone, int total) {
        return gone >= PROTECT_FROM && gone * 2 > total;
    }

    /** @param known the punishment as the forum holds it open, or null when it doesn't */
    private void queueIfDifferent(@NotNull Cycle cycle, @NotNull PunishmentRecord record, @Nullable OpenPunishment known) {
        if (this.refused.contains(record.id()) || this.givenUp.contains(record.id())) {
            return;
        }
        // Labelled here, while the active list is fresh: past the first fifty it is sent in a later cycle.
        PunishmentRecord labelled = labelled(cycle, record);
        if (known == null ? labelled.open(this.clock.instant()) : labelled.lifted() || differs(labelled, known)) {
            queue(labelled);
        }
    }

    private static boolean differs(@NotNull PunishmentRecord record, @NotNull OpenPunishment known) {
        // Once the forum has a deportation, a report that calls it a mute can't change its type or reason.
        boolean keepsLabel = known.type() == PunishmentType.DEPORTATION && record.type() == PunishmentType.MUTE;
        return !sameEnd(record.endsAt(), known.endsAt())
                || !keepsLabel && (record.type() != known.type() || !record.reason().equals(known.reason()));
    }

    /** The forum keeps whole seconds. */
    private static boolean sameEnd(@Nullable Instant one, @Nullable Instant other) {
        return one == null || other == null ? one == other
                : Duration.between(one, other).abs().compareTo(Duration.ofSeconds(1)) < 0;
    }

    /** Updates the working copy with a punishment the forum has stored. */
    private void storedOnForum(@NotNull PunishmentRecord record) {
        if (this.open == null) {
            return;
        }
        if (record.open(this.clock.instant())) {
            this.open.put(record.id(), new OpenPunishment(record.id(), record.type(), record.reason(), record.endsAt()));
        } else {
            this.open.remove(record.id());
        }
    }

    // Sending

    /** Sends the first of the outbox and of the removals. Returns false when the lease turned out to be lost. */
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
     * Sends one batch, with the first of the removals, unless there is nothing in it, and acts on each result. Every batch goes through
     * here. Returns false when the lease turned out to be lost: nothing was stored, and nothing more may
     * be sent as its holder.
     */
    private boolean send(@NotNull Cycle cycle, @NotNull List<PunishmentRecord> records, @Nullable HistoryCursor cursor,
                         boolean historyEnd) {
        // Only the lease holder's check finds any, and they are forgotten with the lease.
        List<Long> removed = this.removals.stream().limit(ForumApi.BATCH_LIMIT).toList();
        if (records.isEmpty() && removed.isEmpty() && cursor == null && !historyEnd) {
            return true;
        }
        PunishmentBatch batch = new PunishmentBatch(records, removed, cursor, historyEnd);
        try {
            return send(cycle, batch);
        } catch (ForumException turnedDown) {
            if (turnedDown.kind() != ForumException.Kind.BAD_RESPONSE || records.isEmpty()) {
                throw turnedDown;
            }
            return sendInParts(cycle, batch, turnedDown);
        }
    }

    /**
     * Sends a batch that was turned down as a whole again, in ever smaller parts: a firewall in front of the forum
     * may dislike one reason. That one is given up on, once something else has shown that the rest gets through.
     */
    private boolean sendInParts(@NotNull Cycle cycle, @NotNull PunishmentBatch batch, @NotNull ForumException turnedDown) {
        Deque<List<PunishmentRecord>> parts = new ArrayDeque<>();
        List<PunishmentRecord> blocked = new ArrayList<>();
        boolean othersArrive = false;
        if (batch.punishments().size() > 1) {
            addHalves(parts, batch.punishments());
        } else if (batch.removed().isEmpty() && batch.cursor() == null && !batch.historyEnd()) {
            // It has been tried alone already.
            blocked.addAll(batch.punishments());
        } else {
            parts.add(batch.punishments());
        }
        while (!parts.isEmpty()) {
            if (cycle.stop()) {
                return false;
            }
            List<PunishmentRecord> part = parts.remove();
            try {
                if (!send(cycle, new PunishmentBatch(part, List.of(), null, false))) {
                    return false;
                }
                othersArrive = true;
            } catch (ForumException failure) {
                if (failure.kind() != ForumException.Kind.BAD_RESPONSE) {
                    throw failure;
                }
                if (part.size() > 1) {
                    addHalves(parts, part);
                } else {
                    blocked.addAll(part);
                }
            }
            if (othersArrive) {
                // At once, so that an outage before the last part doesn't make the next cycle look for them again.
                blocked.forEach(record -> giveUpBlocked(record, turnedDown));
                blocked.clear();
            }
        }
        // The cursor must not pass a punishment that is to be tried again, nor a full read end without one.
        boolean allAnswered = batch.punishments().stream()
                .allMatch(record -> blocked.contains(record) || !this.outbox.containsKey(record.id()));
        HistoryCursor cursor = allAnswered ? batch.cursor() : null;
        boolean historyEnd = allAnswered && batch.historyEnd() && blocked.isEmpty() && this.unstored.isEmpty();
        if (!batch.removed().isEmpty() || cursor != null || historyEnd) {
            if (!send(cycle, new PunishmentBatch(List.of(), batch.removed(), cursor, historyEnd))) {
                return false;
            }
            othersArrive = true;
        }
        boolean keepTrying = false;
        for (PunishmentRecord record : blocked) {
            long id = record.id();
            if (othersArrive || this.unstored.containsKey(id) || this.storeFailures.merge(id, 1, Integer::sum) >= TRIES) {
                giveUpBlocked(record, turnedDown);
            } else {
                keepTrying = true;
            }
        }
        if (keepTrying) {
            throw turnedDown;
        }
        return true;
    }

    /** Adds both halves to the front, the first half first. */
    private static void addHalves(@NotNull Deque<List<PunishmentRecord>> parts, @NotNull List<PunishmentRecord> records) {
        int half = records.size() / 2;
        parts.addFirst(records.subList(half, records.size()));
        parts.addFirst(records.subList(0, half));
    }

    private void giveUpBlocked(@NotNull PunishmentRecord record, @NotNull ForumException why) {
        giveUp(record, "Punishment " + record.id() + " can't be sent: " + why.getMessage()
                + ". The server that syncs punishments tries again every " + REFETCH_EVERY.toMinutes() + " minutes.");
    }

    private boolean send(@NotNull Cycle cycle, @NotNull PunishmentBatch batch) {
        List<PunishmentRecord> records = batch.punishments();
        List<Long> removed = batch.removed();
        switch (this.forum.reportPunishments(cycle.source().id(), this.instance, batch)) {
            case PunishmentReply.LeaseNotHeld ignored -> {
                leaseLost();
                return false;
            }
            case PunishmentReply.Results reply -> {
                for (int i = 0; i < records.size(); i++) {
                    settle(records.get(i), reply.results().get(i));
                }
                removed.forEach(this.removals::remove);
                if (this.open != null) {
                    this.open.keySet().removeAll(removed);
                }
                return true;
            }
        }
    }

    private void settle(@NotNull PunishmentRecord record, @NotNull PunishmentResult result) {
        long id = record.id();
        switch (result) {
            case PunishmentResult.Stored ignored -> {
                done(id);
                this.unstored.remove(id);
                this.givenUp.remove(id);
                storedOnForum(record);
            }
            case PunishmentResult.StoreFailed ignored -> {
                if (this.storeFailures.merge(id, 1, Integer::sum) < TRIES) {
                    queue(record);
                    return;
                }
                giveUp(record, "The forum couldn't store punishment " + id + ". See the forum's error log.");
            }
            case PunishmentResult.Refused refused -> refused(id, refused.code());
        }
    }

    /** Leaves a punishment until the open list is fetched again. The warning is logged the first time. */
    private void giveUp(@NotNull PunishmentRecord record, @NotNull String warning) {
        done(record.id());
        this.givenUp.add(record.id());
        if (!this.unstored.containsKey(record.id())) {
            this.logger.warning(warning);
        }
        this.unstored.merge(record.id(), record, PunishmentSync::better);
    }

    /** The forum will never take this one. */
    private void refused(long id, @NotNull String why) {
        done(id);
        this.unstored.remove(id);
        this.refused.add(id);
        this.logger.warning("The forum refused punishment " + id + ": " + why + ".");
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
