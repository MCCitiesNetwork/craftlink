package com.minecraftcitiesnetwork.craftlink.punishment;

import java.util.UUID;
import org.jetbrains.annotations.NotNull;

/** Recognises punishments that another plugin gave through the source, such as deportations among mutes. */
public interface PunishmentLabeller {

    /** The label's name in the API. */
    @NotNull String label();

    /**
     * The punishment as it should be shown, or itself when it isn't one of these, or already labelled.
     *
     * @param active on an active list read in this same cycle; an older list doesn't count
     */
    @NotNull PunishmentRecord label(@NotNull PunishmentRecord record, boolean active);

    /** Whether the player has one of these now. Throws when that isn't known. */
    boolean hasOne(@NotNull UUID player);
}
