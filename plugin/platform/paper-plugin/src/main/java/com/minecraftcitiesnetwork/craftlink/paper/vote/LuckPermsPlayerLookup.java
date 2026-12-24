package com.minecraftcitiesnetwork.craftlink.paper.vote;

import com.minecraftcitiesnetwork.craftlink.Stopping;
import com.minecraftcitiesnetwork.craftlink.vote.PlayerLookup;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BiFunction;
import java.util.function.Function;
import net.luckperms.api.LuckPerms;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Finds players by name in LuckPerms' database, which knows everyone who joined a server that shares it. */
public final class LuckPermsPlayerLookup implements PlayerLookup {

    private static final Duration LIMIT = Duration.ofSeconds(10);

    private final Function<String, CompletableFuture<@Nullable UUID>> database;
    private final BiFunction<UUID, String, Optional<String>> ownName;
    private final Duration limit;

    /**
     * @param database gives null for a name it doesn't know
     * @param ownName the player's name with their own capitals, by their ID and the typed name, if the server knows it
     */
    LuckPermsPlayerLookup(@NotNull Function<String, CompletableFuture<@Nullable UUID>> database,
                          @NotNull BiFunction<UUID, String, Optional<String>> ownName, @NotNull Duration limit) {
        this.database = database;
        this.ownName = ownName;
        this.limit = limit;
    }

    public static @NotNull LuckPermsPlayerLookup create(@NotNull LuckPerms luckPerms, @NotNull Server server) {
        return new LuckPermsPlayerLookup(name -> luckPerms.getUserManager().lookupUniqueId(name),
                (player, typedName) -> ownName(server, player, typedName), LIMIT);
    }

    /**
     * LuckPerms keeps names in small letters, so the capitals come from the server. This runs off the main thread, and
     * reads only the server's memory: the list of players can be read from any thread, and the cache has a lock. Paper
     * looks for an online player before the cache without one, which can at worst miss somebody who is just joining.
     */
    private static @NotNull Optional<String> ownName(@NotNull Server server, @NotNull UUID player, @NotNull String typedName) {
        for (Player online : server.getOnlinePlayers()) {
            if (online.getUniqueId().equals(player)) {
                return Optional.of(online.getName());
            }
        }
        OfflinePlayer cached = server.getOfflinePlayerIfCached(typedName);
        // The name may have changed hands since the server last saw it.
        return cached != null && cached.getUniqueId().equals(player) ? Optional.ofNullable(cached.getName()) : Optional.empty();
    }

    @Override
    public @NotNull Optional<Found> find(@NotNull String typedName) {
        CompletableFuture<@Nullable UUID> asked = this.database.apply(typedName);
        UUID player;
        try {
            player = asked.get(this.limit.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            asked.cancel(false);
            throw new Unavailable("LuckPerms took over " + this.limit.toSeconds() + " seconds to look up a voter's name", ex);
        } catch (ExecutionException ex) {
            throw new Unavailable("LuckPerms could not look up a voter's name: " + ex.getCause(), ex.getCause());
        } catch (InterruptedException ex) {
            throw Stopping.interrupted(ex);
        }
        return player == null ? Optional.empty()
                : Optional.of(new Found(player, this.ownName.apply(player, typedName).orElse(typedName)));
    }
}
