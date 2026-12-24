package com.minecraftcitiesnetwork.craftlink.forum;

import com.minecraftcitiesnetwork.craftlink.punishment.HistoryCursor;
import org.jetbrains.annotations.Nullable;

/** The forum's answer to a request for the lease on a punishment source. One server at a time holds it. */
public sealed interface PunishmentLease {

    /** An older forum, which takes no punishments. */
    record Unsupported() implements PunishmentLease {
    }

    /** Another server holds it. */
    record Refused() implements PunishmentLease {
    }

    /**
     * @param cursor the last punishment the forum took from history; null to start from the beginning
     * @param fullRead whether history is being read from the start
     */
    record Granted(@Nullable HistoryCursor cursor, boolean fullRead) implements PunishmentLease {
    }
}
