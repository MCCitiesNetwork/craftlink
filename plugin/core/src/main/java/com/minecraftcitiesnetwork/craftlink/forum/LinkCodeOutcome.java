package com.minecraftcitiesnetwork.craftlink.forum;

import org.jetbrains.annotations.NotNull;

/** What the forum said when asked for a link code. */
public sealed interface LinkCodeOutcome {

    /** A one-time link the player can open. */
    record Issued(@NotNull String url) implements LinkCodeOutcome {
    }

    /** The Minecraft account is already linked, to this forum user. */
    record AlreadyLinked(@NotNull String forumUsername) implements LinkCodeOutcome {
    }
}
