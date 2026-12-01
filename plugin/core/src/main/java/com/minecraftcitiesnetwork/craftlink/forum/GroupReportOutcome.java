package com.minecraftcitiesnetwork.craftlink.forum;

/** What the forum did with a player's group report. */
public sealed interface GroupReportOutcome {

    /** The forum stored the report and applied the player's forum groups. */
    record Applied() implements GroupReportOutcome {
    }

    /** The player isn't linked, so the forum stored nothing. */
    record NotLinked() implements GroupReportOutcome {
    }
}
