package com.minecraftcitiesnetwork.craftlink.forum;

import java.util.List;
import org.jetbrains.annotations.NotNull;

/** The forum's answer to a batch of punishments. */
public sealed interface PunishmentReply {

    /** Another server holds the lease now, so nothing in the batch was stored. */
    record LeaseNotHeld() implements PunishmentReply {
    }

    /** @param results one for each punishment, in the order sent */
    record Results(@NotNull List<PunishmentResult> results) implements PunishmentReply {
    }
}
