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
import java.util.concurrent.Executor;
import java.util.function.Function;
import java.util.stream.Collectors;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.context.ImmutableContextSet;
import net.luckperms.api.model.group.Group;
import net.luckperms.api.query.QueryOptions;
import net.luckperms.api.track.Track;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Reads a player's groups from LuckPerms, loading offline players from its database. Runs only on a
 * server, so it is verified live; the rules it uses are unit tested.
 */
public final class LuckPermsGroupSource implements GroupSource {

    // No server or world context: only groups that apply everywhere count, as the forum has one set of groups.
    private static final QueryOptions GLOBAL = QueryOptions.contextual(ImmutableContextSet.empty());

    private final LuckPerms luckPerms;
    private final Executor mainThread;
    private final Function<UUID, @Nullable String> names;

    /**
     * @param names the player's name as this server knows it, or null. LuckPerms may store names in
     *              lower case, so the server's own player cache is used instead.
     */
    public LuckPermsGroupSource(@NotNull LuckPerms luckPerms, @NotNull Executor mainThread,
                                @NotNull Function<UUID, @Nullable String> names) {
        this.luckPerms = luckPerms;
        this.mainThread = mainThread;
        this.names = names;
    }

    @Override
    public @NotNull CompletableFuture<Optional<PlayerGroups>> load(@NotNull UUID player) {
        return this.luckPerms.getUserManager().loadUser(player).thenApplyAsync(user -> {
            if (user == null) {
                return Optional.<PlayerGroups>empty();
            }
            Set<String> groups = user.getInheritedGroups(GLOBAL).stream().map(Group::getName).collect(Collectors.toSet());
            Map<String, List<String>> tracks = this.luckPerms.getTrackManager().getLoadedTracks().stream()
                    .collect(Collectors.toMap(Track::getName, Track::getGroups));
            return Optional.of(new PlayerGroups(this.names.apply(player), groups, TrackRule.tracksHolding(groups, tracks)));
        }, this.mainThread);
    }
}
