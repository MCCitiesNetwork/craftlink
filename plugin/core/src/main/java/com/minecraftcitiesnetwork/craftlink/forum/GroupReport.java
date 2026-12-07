package com.minecraftcitiesnetwork.craftlink.forum;

import java.util.Set;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** One player's LuckPerms groups and tracks, as reported to the forum. A null name leaves the forum's stored name as it is. */
public record GroupReport(@NotNull UUID player, @Nullable String name, @NotNull Set<String> groups,
                          @NotNull Set<String> tracks) {
}
