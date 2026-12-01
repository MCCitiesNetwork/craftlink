package com.minecraftcitiesnetwork.craftlink.paper.groups;

import com.minecraftcitiesnetwork.craftlink.groups.GroupSource;
import com.minecraftcitiesnetwork.craftlink.groups.PlayerGroups;
import com.minecraftcitiesnetwork.craftlink.groups.TrackRule;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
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
 * database. LuckPerms' API is thread-safe, so this runs off the main thread. Verified live; the rules
 * it uses are unit tested.
 */
public final class LuckPermsGroupSource implements GroupSource {

    // No server or world context: only groups that apply everywhere count, as the forum has one set of groups.
    private static final QueryOptions GLOBAL = QueryOptions.contextual(ImmutableContextSet.empty());

    private final LuckPerms luckPerms;

    public LuckPermsGroupSource(@NotNull LuckPerms luckPerms) {
        this.luckPerms = luckPerms;
    }

    @Override
    public @NotNull CompletableFuture<Optional<PlayerGroups>> load(@NotNull UUID player) {
        UserManager users = this.luckPerms.getUserManager();
        User online = users.getUser(player);
        CompletableFuture<User> loading = online != null ? CompletableFuture.completedFuture(online) : users.loadUser(player);
        return loading.thenApply(user -> {
            if (user == null) {
                return Optional.empty();
            }
            Set<String> groups = user.getInheritedGroups(GLOBAL).stream().map(Group::getName).collect(Collectors.toSet());
            Map<String, List<String>> tracks = this.luckPerms.getTrackManager().getLoadedTracks().stream()
                    .collect(Collectors.toMap(Track::getName, Track::getGroups));
            return Optional.of(new PlayerGroups(groups, TrackRule.tracksHolding(groups, tracks)));
        });
    }
}
