package com.minecraftcitiesnetwork.craftlink.forum;

import org.jetbrains.annotations.NotNull;

/** What became of one player's groups in a report to the forum. */
public sealed interface GroupResult {

    /** The forum took them, or the player isn't linked, so there was nothing to store. */
    GroupResult TAKEN = new Taken();
    /** Storing them failed on the forum. It may be about this one record, so it counts against the player. */
    GroupResult STORE_FAILED = new StoreFailed();
    /** Not sent, because an earlier report in a one-at-a-time batch met a server error. */
    GroupResult NOT_SENT = new NotSent();

    /** The forum refused them: its error code, or on a forum without batches, the error. */
    static @NotNull GroupResult refused(@NotNull String reason) {
        return new Refused(reason);
    }

    record Taken() implements GroupResult {
    }

    record StoreFailed() implements GroupResult {
    }

    record NotSent() implements GroupResult {
    }

    record Refused(@NotNull String reason) implements GroupResult {
    }
}
