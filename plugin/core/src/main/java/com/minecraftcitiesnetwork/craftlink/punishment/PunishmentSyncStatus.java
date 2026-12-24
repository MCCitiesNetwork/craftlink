package com.minecraftcitiesnetwork.craftlink.punishment;

import java.time.Instant;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Where the punishment sync stands, for /craftlink status.
 *
 * @param lastSync when this server last synced; set while {@code SYNCING}, else null
 * @param removalsHeld whether most open punishments are missing from the source, so none are removed
 */
public record PunishmentSyncStatus(@NotNull State state, @Nullable Instant lastSync, boolean removalsHeld) {

    /** Who syncs punishments, or why nobody here does. */
    public enum State {
        /** No module supplies punishments. */
        NO_SOURCE,
        /** Not synced yet. */
        WAITING,
        /** The forum is older than this plugin and takes no punishments. */
        UNSUPPORTED,
        /** Another server holds the lease. */
        OTHER_SERVER,
        SYNCING,
        /** The forum answers, but failed a request about punishments. It is tried again each minute. */
        FORUM_ERROR,
        /** An unexpected error stopped the source until a restart. */
        STOPPED
    }
}
