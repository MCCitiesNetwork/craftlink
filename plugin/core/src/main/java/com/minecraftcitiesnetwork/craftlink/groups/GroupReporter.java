package com.minecraftcitiesnetwork.craftlink.groups;

import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.GroupReport;
import com.minecraftcitiesnetwork.craftlink.forum.GroupResult;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import com.minecraftcitiesnetwork.craftlink.job.JobOutcome;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.logging.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Reports players' groups to the forum. Changes are marked from any thread and reported together on
 * the next flush, in one request, so a burst of changes to one player sends one report. A flush that
 * meets an outage, of the forum or the permission plugin, or a failure of the whole request, throws
 * and leaves everyone marked, so it costs one request, not one per player, and the poller backs off.
 * The forum takes or refuses each player on its own. A refusal concerns only that player: it is
 * logged and the player dropped, so it can't hold up everyone else. A player the forum couldn't store
 * may be a passing blip or a record the forum can't handle, so the player is marked again, behind
 * the others, and is dropped only after {@link #SERVER_ERROR_TRIES} in a row.
 *
 * <p>A flush reports at most {@link #FLUSH_LIMIT} players, so a backlog built up during an outage is
 * worked off over several cycles instead of holding up one cycle's jobs.
 *
 * <p>Resync jobs from the forum go through {@link #resync}, which reports a batch's players at once.
 */
public final class GroupReporter {

    public static final int FLUSH_LIMIT = ForumApi.BATCH_LIMIT;
    /** Server errors in a row that drop a player until their next change. */
    public static final int SERVER_ERROR_TRIES = 3;

    private final ForumApi forum;
    private final GroupSource source;
    private final Logger logger;
    // The name the player had when marked (from joining or linking), or empty when unknown. In the order
    // marked, so a player put back after a failure goes to the end. Iterate it only while holding its lock.
    private final Map<UUID, Optional<String>> marked = Collections.synchronizedMap(new LinkedHashMap<>());
    // Server errors in a row since the player's last change. A new mark clears it.
    private final Map<UUID, Integer> serverErrors = new ConcurrentHashMap<>();

    public GroupReporter(@NotNull ForumApi forum, @NotNull GroupSource source, @NotNull Logger logger) {
        this.forum = forum;
        this.source = source;
        this.logger = logger;
    }

    /**
     * Marks a player's groups as changed. Safe from any thread.
     *
     * @param name their Minecraft name when known for certain (on join or link), else null: the forum
     *             then keeps the name it has
     */
    public void mark(@NotNull UUID player, @Nullable String name) {
        this.marked.merge(player, Optional.ofNullable(name), GroupReporter::newerName);
        this.serverErrors.remove(player);
    }

    /**
     * Reports up to {@link #FLUSH_LIMIT} marked players in one request, on the CraftLink thread, in
     * the order they were marked. Throws an outage, a {@link ForumException} for the whole request or
     * {@link GroupSource.Unavailable}, leaving them all marked. Does nothing when CraftLink is stopping.
     *
     * @param stopping whether CraftLink is stopping
     */
    public void flush(@NotNull BooleanSupplier stopping) {
        if (stopping.getAsBoolean()) {
            return;
        }
        Map<UUID, Optional<String>> taken = new LinkedHashMap<>();
        synchronized (this.marked) {
            // Unmarked first, so a change arriving while this report is in flight marks the player again.
            for (UUID player : this.marked.keySet().stream().limit(FLUSH_LIMIT).toList()) {
                taken.put(player, this.marked.remove(player));
            }
        }
        List<GroupReport> reports = new ArrayList<>();
        try {
            // A copy, since a player who can't be loaded leaves taken.
            for (Map.Entry<UUID, Optional<String>> entry : List.copyOf(taken.entrySet())) {
                UUID player = entry.getKey();
                String name = entry.getValue().orElse(null);
                load(player, reason -> {
                    taken.remove(player);
                    dropped(player, reason);
                }).ifPresent(groups -> reports.add(report(player, name, groups)));
            }
            if (reports.isEmpty()) {
                return;
            }
            List<GroupResult> results = this.forum.reportGroups(reports);
            for (int i = 0; i < reports.size(); i++) {
                UUID player = reports.get(i).player();
                settle(player, taken.remove(player), results.get(i));
            }
        } catch (RuntimeException failure) {
            // An outage or the whole request failing: everyone not yet settled waits for the next flush.
            taken.forEach(this::putBack);
            throw failure;
        }
    }

    /**
     * For a batch of resync jobs: loads and reports their players now, in one request, without names,
     * so the forum keeps the ones it has. A player who can't be loaded fails that job alone. Jobs not
     * started when {@code mayStart} says no are left. Throws an outage or a failure of the whole
     * request, leaving every job for its lease to run out.
     */
    public @NotNull List<JobOutcome> resync(@NotNull List<Job> jobs, @NotNull BooleanSupplier mayStart) {
        JobOutcome[] outcomes = new JobOutcome[jobs.size()];
        Arrays.fill(outcomes, JobOutcome.LEFT);
        List<Integer> reported = new ArrayList<>();
        List<GroupReport> reports = new ArrayList<>();
        for (int i = 0; i < jobs.size() && mayStart.getAsBoolean(); i++) {
            int index = i;
            UUID player = jobs.get(i).player();
            load(player, reason -> outcomes[index] = JobOutcome.failed(reason)).ifPresent(groups -> {
                reports.add(report(player, null, groups));
                reported.add(index);
            });
        }
        if (!reports.isEmpty()) {
            List<GroupResult> results = this.forum.reportGroups(reports);
            for (int i = 0; i < reported.size(); i++) {
                outcomes[reported.get(i)] = outcomeOf(results.get(i));
            }
        }
        return Arrays.asList(outcomes);
    }

    private static @NotNull JobOutcome outcomeOf(@NotNull GroupResult result) {
        return switch (result) {
            case GroupResult.Taken ignored -> JobOutcome.DONE;
            case GroupResult.NotSent ignored -> JobOutcome.LEFT;
            case GroupResult.StoreFailed ignored -> JobOutcome.failed("The forum couldn't store the groups");
            case GroupResult.Refused refused -> JobOutcome.failed("The forum refused the groups: " + refused.reason());
        };
    }

    /**
     * The player's groups, or empty when loading them failed for this player alone, which is passed to
     * {@code failed}. An outage of the permission plugin, or a stop, is thrown.
     */
    private @NotNull Optional<PlayerGroups> load(@NotNull UUID player, @NotNull Consumer<String> failed) {
        try {
            return Optional.of(this.source.load(player));
        } catch (CancellationException | GroupSource.Unavailable stop) {
            throw stop;
        } catch (RuntimeException failure) {
            failed.accept(failure.getMessage() != null ? failure.getMessage() : failure.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    /** Acts on the forum's result for one player of a flush. */
    private void settle(@NotNull UUID player, @NotNull Optional<String> name, @NotNull GroupResult result) {
        switch (result) {
            case GroupResult.Taken ignored -> this.serverErrors.remove(player);
            case GroupResult.NotSent ignored -> putBack(player, name);
            case GroupResult.StoreFailed ignored -> serverError(player, name, "the forum couldn't store them");
            case GroupResult.Refused refused -> dropped(player, "the forum refused them: " + refused.reason());
        }
    }

    private static @NotNull GroupReport report(@NotNull UUID player, @Nullable String name, @NotNull PlayerGroups groups) {
        return new GroupReport(player, name, groups.groups(), groups.tracks());
    }

    /** Keeps the player marked for another try, until they have had too many server errors in a row. */
    private void serverError(@NotNull UUID player, @NotNull Optional<String> name, @NotNull String reason) {
        if (this.marked.containsKey(player)) {
            // Changed again while the report was in flight: that change gets its own tries.
            putBack(player, name);
            return;
        }
        if (this.serverErrors.merge(player, 1, Integer::sum) < SERVER_ERROR_TRIES) {
            putBack(player, name);
            return;
        }
        dropped(player, reason);
    }

    /** A mark made while the report was in flight is newer, so it wins. */
    private void putBack(@NotNull UUID player, @NotNull Optional<String> name) {
        this.marked.merge(player, name, (newer, stale) -> newerName(stale, newer));
    }

    private void dropped(@NotNull UUID player, @NotNull String reason) {
        this.serverErrors.remove(player);
        this.logger.warning("Could not report the groups of player " + player + ": " + reason
                + ". They are reported again on their next change or join.");
    }

    private static @NotNull Optional<String> newerName(@NotNull Optional<String> current, @NotNull Optional<String> incoming) {
        return incoming.isPresent() ? incoming : current;
    }
}
