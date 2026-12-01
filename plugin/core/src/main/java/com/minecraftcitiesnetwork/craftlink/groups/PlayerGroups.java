package com.minecraftcitiesnetwork.craftlink.groups;

import java.util.Set;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * A player's LuckPerms groups and tracks.
 *
 * @param name the Minecraft name LuckPerms stores, or null when it has none
 */
public record PlayerGroups(@Nullable String name, @NotNull Set<String> groups, @NotNull Set<String> tracks) {

    public PlayerGroups {
        groups = Set.copyOf(groups);
        tracks = Set.copyOf(tracks);
    }
}
