package com.minecraftcitiesnetwork.craftlink.vote;

import com.minecraftcitiesnetwork.craftlink.Outage;
import java.util.Optional;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;

/** Finds players by name: LuckPerms on a server, a map in tests. Called on the CraftLink thread. */
@FunctionalInterface
public interface PlayerLookup {

    /**
     * The player with this name, whatever its capitals, or empty when nobody with it has ever joined.
     *
     * @throws Unavailable when it can't be told right now
     */
    @NotNull Optional<Found> find(@NotNull String typedName);

    /** @param name with the player's own capitals when the server knows them, else as asked */
    record Found(@NotNull UUID player, @NotNull String name) {
    }

    /** Players can't be looked up right now, such as when the database is down. */
    final class Unavailable extends Outage {

        public Unavailable(@NotNull String message, @NotNull Throwable cause) {
            super(message, cause);
        }
    }
}
