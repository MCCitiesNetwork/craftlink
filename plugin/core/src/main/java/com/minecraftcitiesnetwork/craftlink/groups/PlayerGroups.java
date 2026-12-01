package com.minecraftcitiesnetwork.craftlink.groups;

import java.util.Set;
import org.jetbrains.annotations.NotNull;

/** A player's LuckPerms groups and the tracks holding any of them. */
public record PlayerGroups(@NotNull Set<String> groups, @NotNull Set<String> tracks) {

    public PlayerGroups {
        groups = Set.copyOf(groups);
        tracks = Set.copyOf(tracks);
    }
}
