package com.minecraftcitiesnetwork.craftlink.groups;

import java.util.UUID;
import org.jetbrains.annotations.NotNull;

/** Where a player's groups come from: LuckPerms on a server, a map in tests. Called on the poll thread. */
@FunctionalInterface
public interface GroupSource {

    /**
     * The player's groups, loading them if needed. A player the permission plugin has never seen has
     * its default groups: LuckPerms makes a fresh user for an unknown UUID rather than reporting none.
     */
    @NotNull PlayerGroups load(@NotNull UUID player);
}
