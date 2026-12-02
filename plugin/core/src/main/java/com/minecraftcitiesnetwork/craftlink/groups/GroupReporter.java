package com.minecraftcitiesnetwork.craftlink.groups;

import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Reports players' groups to the forum. Changes are marked from any thread and reported together on
 * the next flush, so a burst of changes to one player sends one report. A flush stops at the first
 * connection failure and leaves the rest marked, so an outage costs one request, not one per player.
 * A failure that concerns only one player (the forum turns the report down, or LuckPerms can't load
 * them) is logged and that player dropped, so it can't hold up everyone else.
 *
 * <p>A flush reports at most {@link #FLUSH_LIMIT} players, so a backlog built up during an outage is
 * worked off over several cycles instead of holding up one cycle's jobs.
 */
public final class GroupReporter {

    public static final int FLUSH_LIMIT = 50;

    private final ForumApi forum;
    private final GroupSource source;
    private final Logger logger;
    // The name the player had when marked (from joining or linking), or empty when unknown.
    private final Map<UUID, Optional<String>> marked = new ConcurrentHashMap<>();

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
    }

    /**
     * Reports up to {@link #FLUSH_LIMIT} marked players, one at a time, on the poll thread. Throws
     * the {@link ForumException}, leaving the rest marked, when the connection fails.
     */
    public void flush() {
        for (UUID player : this.marked.keySet().stream().limit(FLUSH_LIMIT).toList()) {
            flushOne(player);
        }
    }

    /** Loads and reports one player now. Throws when LuckPerms can't load them or the forum can't be told. */
    public void resync(@NotNull UUID player) {
        report(player, null);
    }

    private void flushOne(@NotNull UUID player) {
        // Unmarked first, so a change arriving while this report is in flight marks the player again.
        Optional<String> name = this.marked.remove(player);
        if (name == null) {
            return;
        }
        try {
            report(player, name.orElse(null));
        } catch (ForumException failure) {
            // Anything but a bad response is about the connection, so worth retrying for everyone.
            if (failure.kind() != ForumException.Kind.BAD_RESPONSE) {
                // A mark made while the report was in flight is newer, so it wins.
                this.marked.merge(player, name, (newer, stale) -> newerName(stale, newer));
                throw failure;
            }
            dropped(player, failure);
        } catch (CancellationException stopping) {
            this.marked.merge(player, name, (newer, stale) -> newerName(stale, newer));
            throw stopping;
        } catch (RuntimeException failure) {
            // LuckPerms couldn't load the player.
            dropped(player, failure);
        }
    }

    private void report(@NotNull UUID player, @Nullable String name) {
        PlayerGroups groups = this.source.load(player);
        this.forum.reportGroups(player, name, groups.groups(), groups.tracks());
    }

    private void dropped(@NotNull UUID player, @NotNull RuntimeException failure) {
        this.logger.warning("Could not report the groups of player " + player + ": " + failure.getMessage()
                + ". They are reported again on their next change or join.");
    }

    private static @NotNull Optional<String> newerName(@NotNull Optional<String> current, @NotNull Optional<String> incoming) {
        return incoming.isPresent() ? incoming : current;
    }
}
