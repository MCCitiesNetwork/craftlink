package com.minecraftcitiesnetwork.craftlink.groups;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.jetbrains.annotations.NotNull;

/** Where a player's groups come from: LuckPerms on a server, a map in tests. */
@FunctionalInterface
public interface GroupSource {

    /**
     * The player's groups. A player the permission plugin has never seen has its default groups:
     * LuckPerms makes a fresh user for an unknown UUID rather than reporting none.
     */
    @NotNull CompletableFuture<PlayerGroups> load(@NotNull UUID player);
}
