package com.minecraftcitiesnetwork.craftlink.forum;

import org.jetbrains.annotations.NotNull;

/** What became of one punishment in a batch. */
public sealed interface PunishmentResult {

    record Stored() implements PunishmentResult {
    }

    /** Storing it failed on the forum, so it is worth sending again. */
    record StoreFailed() implements PunishmentResult {
    }

    /** The forum won't take it, so sending it again won't help. */
    record Refused(@NotNull String code) implements PunishmentResult {
    }
}
