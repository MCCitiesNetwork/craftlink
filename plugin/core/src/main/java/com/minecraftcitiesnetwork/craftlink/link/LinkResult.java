package com.minecraftcitiesnetwork.craftlink.link;

import org.jetbrains.annotations.NotNull;

/** What a player gets back from /link. Each case has its own message. */
public sealed interface LinkResult {

    /** A link the player can open to finish linking. */
    record Issued(@NotNull String url) implements LinkResult {
    }

    /** The player's Minecraft account is already linked to this forum user. */
    record AlreadyLinked(@NotNull String forumUsername) implements LinkResult {
    }

    /**
     * Linking doesn't work right now and staff should look: a rejected key, mismatched versions, a
     * reply the plugin can't use, an unexpected error, or CraftLink stopping.
     */
    record Unavailable() implements LinkResult {
    }

    /** The forum can't be reached right now; trying again later may work. */
    record Unreachable() implements LinkResult {
    }
}
