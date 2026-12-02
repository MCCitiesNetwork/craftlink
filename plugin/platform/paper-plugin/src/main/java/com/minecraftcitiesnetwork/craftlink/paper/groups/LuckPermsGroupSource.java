package com.minecraftcitiesnetwork.craftlink.paper.groups;

import com.minecraftcitiesnetwork.craftlink.Stopping;
import com.minecraftcitiesnetwork.craftlink.groups.GroupSource;
import com.minecraftcitiesnetwork.craftlink.groups.PlayerGroups;
import com.minecraftcitiesnetwork.craftlink.groups.TrackRule;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.context.ImmutableContextSet;
import net.luckperms.api.model.group.Group;
import net.luckperms.api.model.user.User;
import net.luckperms.api.model.user.UserManager;
import net.luckperms.api.query.QueryOptions;
import net.luckperms.api.track.Track;
import org.jetbrains.annotations.NotNull;

/**
 * Reads a player's groups from LuckPerms: online players from memory, offline players from its
 * database, waiting on the CraftLink thread for the load. LuckPerms' API is thread-safe, so this runs off
 * the main thread. Verified live; the rules it uses are unit tested.
 */
public final class LuckPermsGroupSource implements GroupSource {

    // No server or world context: only groups that apply everywhere count, as the forum has one set of groups.
    private static final QueryOptions GLOBAL = QueryOptions.contextual(ImmutableContextSet.empty());

    private static final Duration LOAD_LIMIT = Duration.ofSeconds(10);

    private final LuckPerms luckPerms;

    public LuckPermsGroupSource(@NotNull LuckPerms luckPerms) {
        this.luckPerms = luckPerms;
    }

    @Override
    public @NotNull PlayerGroups load(@NotNull UUID player) {
        UserManager users = this.luckPerms.getUserManager();
        User online = users.getUser(player);
        User user = online != null ? online : loadOffline(users, player);
        Set<String> groups = user.getInheritedGroups(GLOBAL).stream().map(Group::getName).collect(Collectors.toSet());
        Map<String, List<String>> tracks = this.luckPerms.getTrackManager().getLoadedTracks().stream()
                .collect(Collectors.toMap(Track::getName, Track::getGroups));
        return new PlayerGroups(groups, TrackRule.tracksHolding(groups, tracks));
    }

    /** Bounded, so slow storage can't stall the sync loop; interruptible, so the plugin can stop. */
    private static @NotNull User loadOffline(@NotNull UserManager users, @NotNull UUID player) {
        CompletableFuture<User> loading = users.loadUser(player);
        try {
            return loading.get(LOAD_LIMIT.toSeconds(), TimeUnit.SECONDS);
        } catch (TimeoutException ex) {
            loading.cancel(false);
            throw new Unavailable("LuckPerms took over " + LOAD_LIMIT.toSeconds() + " seconds to load " + player, ex);
        } catch (ExecutionException ex) {
            throw new Unavailable("LuckPerms could not load " + player + ": " + ex.getCause(), ex.getCause());
        } catch (InterruptedException ex) {
            throw Stopping.interrupted(ex);
        }
    }
}
