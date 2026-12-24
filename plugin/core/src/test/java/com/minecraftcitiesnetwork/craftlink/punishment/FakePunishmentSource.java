package com.minecraftcitiesnetwork.craftlink.punishment;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** A punishment plugin's database, held in lists a test fills. */
final class FakePunishmentSource implements PunishmentSource {

    static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");

    /** Kept in order by {@link #addHistory}. */
    final List<PunishmentRecord> history = new ArrayList<>();
    final Set<Long> activeIds = new HashSet<>();
    final Map<UUID, String> names = new HashMap<>();
    /** Read from history but left out of the page, like punishments on an address alone. */
    final Set<Long> hidden = new HashSet<>();
    /** Thrown by every call, except that {@link #names} never throws {@link PunishmentSource.Unavailable}. */
    @Nullable RuntimeException failure;
    /** The players of each call to {@link #names}. */
    final List<Set<UUID>> namesAsked = new ArrayList<>();
    /** The IDs of each call to {@link #find}. */
    final List<List<Long>> found = new ArrayList<>();
    int activeCalls;
    /** Runs after each read of history, before the page is returned. */
    Runnable afterHistory = () -> { };

    static @NotNull PunishmentRecord ban(long id) {
        return banAt(id, NOW.minusSeconds(1000).plusSeconds(id));
    }

    static @NotNull PunishmentRecord banAt(long id, @NotNull Instant startedAt) {
        return record(id, PunishmentType.BAN, new UUID(0, id), "Griefing", startedAt, null);
    }

    static @NotNull PunishmentRecord record(long id, @NotNull PunishmentType type, @NotNull UUID player, @NotNull String reason,
                                            @NotNull Instant startedAt, @Nullable Instant endsAt) {
        return new PunishmentRecord(id, type, player, null, reason, null, null, startedAt, endsAt, false, null, null, null, true);
    }

    void addHistory(@NotNull List<PunishmentRecord> records) {
        this.history.addAll(records);
        this.history.sort(Comparator.comparing(PunishmentRecord::startedAt).thenComparing(PunishmentRecord::id));
    }

    void addActive(@NotNull List<PunishmentRecord> records) {
        addHistory(records);
        records.forEach(record -> this.activeIds.add(record.id()));
    }

    void addHidden(@NotNull List<PunishmentRecord> records) {
        addHistory(records);
        records.forEach(record -> this.hidden.add(record.id()));
    }

    @Override
    public @NotNull String id() {
        return "libertybans";
    }

    @Override
    public @NotNull HistoryPage historyAfter(@Nullable HistoryCursor cursor, int limit) {
        fail();
        List<PunishmentRecord> read = this.history.stream().filter(record -> cursor == null
                || record.startedAt().isAfter(cursor.startedAt())
                || record.startedAt().equals(cursor.startedAt()) && record.id() > cursor.id()).limit(limit).toList();
        HistoryCursor last = read.isEmpty() ? null : new HistoryCursor(read.getLast().startedAt(), read.getLast().id());
        List<PunishmentRecord> shown = read.stream().filter(record -> !this.hidden.contains(record.id())).toList();
        this.afterHistory.run();
        return new HistoryPage(shown, last, read.size() < limit);
    }

    @Override
    public @NotNull List<PunishmentRecord> active() {
        this.activeCalls++;
        fail();
        return this.history.stream().filter(record -> this.activeIds.contains(record.id())).toList();
    }

    @Override
    public @NotNull Map<Long, PunishmentRecord> find(@NotNull Collection<Long> ids) {
        this.found.add(List.copyOf(ids));
        fail();
        return this.history.stream().filter(record -> ids.contains(record.id()))
                .collect(Collectors.toMap(PunishmentRecord::id, Function.identity()));
    }

    @Override
    public @NotNull List<PunishmentRecord> recentMutes(@NotNull UUID player, int limit) {
        fail();
        return this.history.reversed().stream().filter(record -> record.type() == PunishmentType.MUTE
                && record.player().equals(player)).limit(limit).toList();
    }

    @Override
    public @NotNull Map<UUID, String> names(@NotNull Set<UUID> players) {
        this.namesAsked.add(Set.copyOf(players));
        if (!(this.failure instanceof Unavailable)) {
            fail();
        }
        return this.names.entrySet().stream().filter(entry -> players.contains(entry.getKey()))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    private void fail() {
        if (this.failure != null) {
            throw this.failure;
        }
    }
}
