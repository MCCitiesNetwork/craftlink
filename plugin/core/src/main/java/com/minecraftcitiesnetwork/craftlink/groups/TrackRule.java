package com.minecraftcitiesnetwork.craftlink.groups;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.jetbrains.annotations.NotNull;

/** A player is on a track when they hold any group the track contains. Their position doesn't matter. */
public final class TrackRule {

    private TrackRule() {
    }

    /**
     * @param tracks each track's name and its groups, in order
     * @return the tracks holding at least one of the groups, sorted
     */
    public static @NotNull Set<String> tracksHolding(@NotNull Set<String> groups, @NotNull Map<String, List<String>> tracks) {
        // LuckPerms stores group names in lower case; compare the same way.
        Set<String> held = groups.stream().map(group -> group.toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
        Set<String> onTracks = new TreeSet<>();
        tracks.forEach((track, trackGroups) -> {
            if (trackGroups.stream().anyMatch(group -> held.contains(group.toLowerCase(Locale.ROOT)))) {
                onTracks.add(track);
            }
        });
        return onTracks;
    }
}
