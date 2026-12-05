package com.minecraftcitiesnetwork.craftlink.groups;

import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.logging.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Reports players' groups to the forum. Changes are marked from any thread and reported together on
 * the next flush, so a burst of changes to one player sends one report. A flush stops at the first
 * outage, of the forum or the permission plugin, and leaves the rest marked, so an outage costs one
 * request, not one per player. A report the forum turns down concerns only that player: it is logged
 * and the player dropped, so it can't hold up everyone else. A server error may be a passing blip or
 * a record the forum can't handle, so the player is marked again, behind the others, and is dropped
 * only after {@link #SERVER_ERROR_TRIES} in a row. A server error also ends the flush: if it is the
 * whole forum failing, one request is spent, not fifty, and the next request to the forum backs the
 * poll off.
 *
 * <p>A flush reports at most {@link #FLUSH_LIMIT} players, so a backlog built up during an outage is
 * worked off over several cycles instead of holding up one cycle's jobs.
 */
public final class GroupReporter {

    public static final int FLUSH_LIMIT = 50;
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
     * Reports up to {@link #FLUSH_LIMIT} marked players, one at a time, on the CraftLink thread. Throws
     * an outage, a {@link ForumException} about the connection or {@link GroupSource.Unavailable},
     * leaving the rest marked. Stops early, also leaving the rest marked, when CraftLink is stopping
     * or after a server error. Players are reported in the order they were marked.
     *
     * @param stopping whether CraftLink is stopping, checked before each player
     */
    public void flush(@NotNull BooleanSupplier stopping) {
        List<UUID> players;
        synchronized (this.marked) {
            players = this.marked.keySet().stream().limit(FLUSH_LIMIT).toList();
        }
        for (UUID player : players) {
            if (stopping.getAsBoolean() || !flushOne(player)) {
                return;
            }
        }
    }

    /** Loads and reports one player now. Throws when LuckPerms can't load them or the forum can't be told. */
    public void resync(@NotNull UUID player) {
        report(player, null);
    }

    /** Returns false when the flush should end here. */
    private boolean flushOne(@NotNull UUID player) {
        // Unmarked first, so a change arriving while this report is in flight marks the player again.
        Optional<String> name = this.marked.remove(player);
        if (name == null) {
            return true;
        }
        try {
            report(player, name.orElse(null));
        } catch (CancellationException stopping) {
            throw stopping;
        } catch (RuntimeException failure) {
            if (ForumException.isOutage(failure)) {
                putBack(player, name);
                throw failure;
            }
            if (failure instanceof ForumException forum && forum.kind() == ForumException.Kind.SERVER_ERROR) {
                serverError(player, name, failure);
                return false;
            }
            // Something about this one player.
            dropped(player, failure);
            return true;
        }
        this.serverErrors.remove(player);
        return true;
    }

    /** Keeps the player marked for another try, until they have had too many server errors in a row. */
    private void serverError(@NotNull UUID player, @NotNull Optional<String> name, @NotNull RuntimeException failure) {
        if (this.marked.containsKey(player)) {
            // Changed again while the report was in flight: that change gets its own tries.
            putBack(player, name);
            return;
        }
        if (this.serverErrors.merge(player, 1, Integer::sum) < SERVER_ERROR_TRIES) {
            putBack(player, name);
            return;
        }
        dropped(player, failure);
    }

    /** A mark made while the report was in flight is newer, so it wins. */
    private void putBack(@NotNull UUID player, @NotNull Optional<String> name) {
        this.marked.merge(player, name, (newer, stale) -> newerName(stale, newer));
    }

    private void report(@NotNull UUID player, @Nullable String name) {
        PlayerGroups groups = this.source.load(player);
        this.forum.reportGroups(player, name, groups.groups(), groups.tracks());
    }

    private void dropped(@NotNull UUID player, @NotNull RuntimeException failure) {
        this.serverErrors.remove(player);
        this.logger.warning("Could not report the groups of player " + player + ": " + failure.getMessage()
                + ". They are reported again on their next change or join.");
    }

    private static @NotNull Optional<String> newerName(@NotNull Optional<String> current, @NotNull Optional<String> incoming) {
        return incoming.isPresent() ? incoming : current;
    }
}
