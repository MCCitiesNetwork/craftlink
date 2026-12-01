package com.minecraftcitiesnetwork.craftlink.groups;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.jetbrains.annotations.NotNull;

/** Where a player's groups come from: LuckPerms on a server, a map in tests. */
@FunctionalInterface
public interface GroupSource {

    /** The player's groups, or empty when the permission plugin has never seen them. */
    @NotNull CompletableFuture<Optional<PlayerGroups>> load(@NotNull UUID player);
}
