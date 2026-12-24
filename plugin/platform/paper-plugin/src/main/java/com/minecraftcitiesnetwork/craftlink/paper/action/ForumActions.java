package com.minecraftcitiesnetwork.craftlink.paper.action;

import com.minecraftcitiesnetwork.craftlink.paper.config.CraftLinkSettings;
import java.util.Set;
import java.util.function.Supplier;
import org.jetbrains.annotations.NotNull;

/**
 * The staff actions this server takes from the forum.
 *
 * @param refused whether config.yml turns them off here
 * @param available what the modules can carry out, whether or not it is refused
 */
public record ForumActions(boolean refused, @NotNull Set<String> available) {

    /** Reads both each time, so a reload or a module that comes or goes counts at once. */
    public static @NotNull Supplier<ForumActions> live(@NotNull Supplier<CraftLinkSettings> settings,
                                                       @NotNull Supplier<Set<String>> available) {
        return () -> new ForumActions(settings.get().refuseForumActions(), available.get());
    }

    /** What the forum may send here. */
    public @NotNull Set<String> offered() {
        return this.refused ? Set.of() : this.available;
    }
}
