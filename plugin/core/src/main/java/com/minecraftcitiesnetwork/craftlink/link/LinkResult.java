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

    /** Linking can't work until staff fix the setup: a rejected key, or mismatched versions. */
    record Unavailable() implements LinkResult {
    }

    /** The forum can't be reached right now; trying again later may work. */
    record Unreachable() implements LinkResult {
    }
}
