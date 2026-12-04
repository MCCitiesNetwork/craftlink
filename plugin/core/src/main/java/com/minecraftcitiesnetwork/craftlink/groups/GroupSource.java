package com.minecraftcitiesnetwork.craftlink.groups;

import com.minecraftcitiesnetwork.craftlink.Outage;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;

/** Where a player's groups come from: LuckPerms on a server, a map in tests. Called on the CraftLink thread. */
@FunctionalInterface
public interface GroupSource {

    /**
     * The player's groups, loading them if needed. A player the permission plugin has never seen has
     * its default groups: LuckPerms makes a fresh user for an unknown UUID rather than reporting none.
     */
    @NotNull PlayerGroups load(@NotNull UUID player);

    /** The permission plugin can't load players right now (slow or unreachable storage): not one player's problem. */
    final class Unavailable extends Outage {

        public Unavailable(@NotNull String message, @NotNull Throwable cause) {
            super(message, cause);
        }
    }
}
