package com.minecraftcitiesnetwork.craftlink.forum;

import org.jetbrains.annotations.NotNull;

/** What became of one vote in a batch. */
public sealed interface VoteResult {

    /** The forum is done with it: counted, already known, or too soon after the same player's last one on that site. */
    record Done() implements VoteResult {
    }

    /** Storing it failed on the forum, so it is worth sending again. */
    record StoreFailed() implements VoteResult {
    }

    /** The forum won't take it, so sending it again won't help. */
    record Refused(@NotNull String code) implements VoteResult {
    }
}
