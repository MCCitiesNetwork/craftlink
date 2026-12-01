package com.minecraftcitiesnetwork.craftlink.groups;

import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Reports players' groups to the forum. Changes are marked from any thread and reported together on
 * the next flush, so a burst of changes to one player sends one report. A flush stops at the first
 * forum failure and leaves the rest marked, so an outage costs one request, not one per player.
 */
public final class GroupReporter {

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

    /** Reports every marked player, one at a time. Fails, leaving the rest marked, if the forum does. */
    public @NotNull CompletableFuture<Void> flush() {
        List<UUID> players = new ArrayList<>(this.marked.keySet());
        CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
        for (UUID player : players) {
            chain = chain.thenCompose(ignored -> flushOne(player));
        }
        return chain;
    }

    /** Loads and reports one player now. Fails when LuckPerms has no such player or the forum can't be told. */
    public @NotNull CompletableFuture<Void> resync(@NotNull UUID player) {
        return loadAndReport(player, null).thenAccept(reported -> {
            if (!reported) {
                throw new IllegalStateException("LuckPerms has no player " + player);
            }
        });
    }

    private @NotNull CompletableFuture<Void> flushOne(@NotNull UUID player) {
        // Unmarked first, so a change arriving while this report is in flight marks the player again.
        Optional<String> name = this.marked.remove(player);
        if (name == null) {
            return CompletableFuture.completedFuture(null);
        }
        return loadAndReport(player, name.orElse(null)).handle((reported, ex) -> {
            if (ex != null) {
                this.marked.merge(player, name, GroupReporter::newerName);
                throw new CompletionException(ex);
            }
            if (!reported) {
                this.logger.warning("LuckPerms has no player " + player + "; not reporting their groups.");
            }
            return null;
        });
    }

    /** Completes with false when LuckPerms has no such player. */
    private @NotNull CompletableFuture<Boolean> loadAndReport(@NotNull UUID player, @Nullable String name) {
        return this.source.load(player).thenCompose(groups -> groups.isEmpty()
                ? CompletableFuture.completedFuture(false)
                : this.forum.reportGroups(player, name, groups.get().groups(), groups.get().tracks()).thenApply(v -> true));
    }

    private static @NotNull Optional<String> newerName(@NotNull Optional<String> current, @NotNull Optional<String> incoming) {
        return incoming.isPresent() ? incoming : current;
    }
}
