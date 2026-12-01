package com.minecraftcitiesnetwork.craftlink.paper.job;

import java.util.UUID;
import org.jetbrains.annotations.NotNull;

/** Fills the placeholders in an operator's on-link command. */
public final class CommandPlaceholders {

    private CommandPlaceholders() {
    }

    public static @NotNull String fill(@NotNull String command, @NotNull String player, @NotNull UUID uuid,
                                       @NotNull String forumUser) {
        return command.replace("<player>", oneLine(player))
                .replace("<uuid>", uuid.toString())
                .replace("<forum_user>", oneLine(forumUser));
    }

    // A value from the forum must never split one console command into two.
    private static @NotNull String oneLine(@NotNull String value) {
        return value.replace("\r", "").replace("\n", "");
    }
}
