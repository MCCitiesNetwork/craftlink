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
import java.util.function.Function;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.model.user.UserManager;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Finds players by name in LuckPerms' database, which knows everyone who joined a server that shares it. */
public final class LuckPermsPlayerLookup implements PlayerLookup {

    private static final Duration LIMIT = Duration.ofSeconds(10);

    private final Function<String, CompletableFuture<@Nullable UUID>> playerByName;
    private final Function<UUID, CompletableFuture<@Nullable String>> nameOfPlayer;
    private final Function<String, Optional<Found>> onServer;
    private final Duration limit;

    /**
     * @param playerByName from the database; gives null for a name it doesn't know
     * @param nameOfPlayer from the database; gives null for a player whose name it doesn't know
     * @param onServer the player this server knows by that name, with their own capitals
     */
    LuckPermsPlayerLookup(@NotNull Function<String, CompletableFuture<@Nullable UUID>> playerByName,
                          @NotNull Function<UUID, CompletableFuture<@Nullable String>> nameOfPlayer,
                          @NotNull Function<String, Optional<Found>> onServer, @NotNull Duration limit) {
        this.playerByName = playerByName;
        this.nameOfPlayer = nameOfPlayer;
        this.onServer = onServer;
        this.limit = limit;
    }

    public static @NotNull LuckPermsPlayerLookup create(@NotNull LuckPerms luckPerms, @NotNull Server server) {
        UserManager users = luckPerms.getUserManager();
        return new LuckPermsPlayerLookup(users::lookupUniqueId, users::lookupUsername, name -> onServer(server, name), LIMIT);
    }

    /**
     * This runs off the main thread, and reads only the server's memory: the list of players can be read from any
     * thread, and the cache has a lock. Paper looks for an online player before the cache without one, which can at
     * worst miss somebody who is just joining.
     */
    private static @NotNull Optional<Found> onServer(@NotNull Server server, @NotNull String typedName) {
        for (Player online : server.getOnlinePlayers()) {
            if (online.getName().equalsIgnoreCase(typedName)) {
                return Optional.of(new Found(online.getUniqueId(), online.getName()));
            }
        }
        OfflinePlayer cached = server.getOfflinePlayerIfCached(typedName);
        return cached == null || cached.getName() == null ? Optional.empty()
                : Optional.of(new Found(cached.getUniqueId(), cached.getName()));
    }

    /** What LuckPerms holds: the player it gave for a name, and the name it has for that player. */
    private record Held(@NotNull UUID player, @Nullable String name) {
    }

    /**
     * LuckPerms saves a player whose name it doesn't know as "null", and gives any one of them for that name. So its
     * answer counts only when it also knows that player by that name. It never does for somebody really called Null,
     * who is found when this server knows them.
     */
    @Override
    public @NotNull Optional<Found> find(@NotNull String typedName) {
        Held held = ask(typedName);
        if (held == null) {
            return Optional.empty();
        }
        Optional<Found> known = this.onServer.apply(typedName);
        if (held.name() == null) {
            return known;
        }
        return !held.name().equalsIgnoreCase(typedName) ? Optional.empty()
                : Optional.of(known.filter(found -> found.player().equals(held.player())).orElse(new Found(held.player(), typedName)));
    }

    /** Null when the database doesn't know the name. */
    private @Nullable Held ask(@NotNull String typedName) {
        CompletableFuture<@Nullable Held> asked = this.playerByName.apply(typedName).thenCompose(player -> player == null
                ? CompletableFuture.completedFuture(null)
                : this.nameOfPlayer.apply(player).thenApply(name -> new Held(player, name)));
        try {
            return asked.get(this.limit.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            asked.cancel(false);
            throw new Unavailable("LuckPerms took over " + this.limit.toSeconds() + " seconds to look up a voter's name", ex);
        } catch (ExecutionException ex) {
            throw new Unavailable("LuckPerms could not look up a voter's name: " + ex.getCause(), ex.getCause());
        } catch (InterruptedException ex) {
            throw Stopping.interrupted(ex);
        }
    }
}
