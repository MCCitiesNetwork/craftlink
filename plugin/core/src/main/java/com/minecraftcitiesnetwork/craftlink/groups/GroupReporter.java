package com.minecraftcitiesnetwork.craftlink.groups;

import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import org.jetbrains.annotations.NotNull;

/**
 * Reports players' groups to the forum. Changes are marked from any thread and reported together
 * on the next flush, so a burst of changes to one player sends one report. A player stays marked
 * when the forum can't be reached, and is reported again on the next flush.
 */
public final class GroupReporter {

    private final ForumApi forum;
    private final GroupSource source;
    private final Logger logger;
    private final Set<UUID> marked = ConcurrentHashMap.newKeySet();

    public GroupReporter(@NotNull ForumApi forum, @NotNull GroupSource source, @NotNull Logger logger) {
        this.forum = forum;
        this.source = source;
        this.logger = logger;
    }

    /** Marks a player's groups as changed. Safe from any thread. */
    public void mark(@NotNull UUID player) {
        this.marked.add(player);
    }

    /** Reports every marked player, one at a time. Never fails. */
    public @NotNull CompletableFuture<Void> flush() {
        List<UUID> players = new ArrayList<>(this.marked);
        CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
        for (UUID player : players) {
            chain = chain.thenCompose(ignored -> flushOne(player));
        }
        return chain;
    }

    /** Loads and reports one player now. Fails when they can't be loaded or the forum can't be told. */
    public @NotNull CompletableFuture<Void> resync(@NotNull UUID player) {
        return this.source.load(player).thenCompose(groups -> {
            if (groups.isEmpty()) {
                return CompletableFuture.failedFuture(new IllegalStateException("LuckPerms has no player " + player));
            }
            return report(player, groups.get());
        });
    }

    private @NotNull CompletableFuture<Void> flushOne(@NotNull UUID player) {
        // Unmarked first, so a change arriving while this report is in flight marks the player again.
        this.marked.remove(player);
        return this.source.load(player)
                .thenCompose(groups -> {
                    if (groups.isEmpty()) {
                        this.logger.warning("LuckPerms has no player " + player + "; not reporting their groups.");
                        return CompletableFuture.completedFuture(null);
                    }
                    return report(player, groups.get());
                })
                .exceptionally(ex -> {
                    this.marked.add(player);
                    return null;
                });
    }

    private @NotNull CompletableFuture<Void> report(@NotNull UUID player, @NotNull PlayerGroups groups) {
        // Applied and NotLinked both mean the forum has what it needs.
        return this.forum.reportGroups(player, groups.name(), groups.groups(), groups.tracks()).thenApply(outcome -> null);
    }
}
