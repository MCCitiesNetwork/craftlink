package com.minecraftcitiesnetwork.craftlink.punishment;

import java.util.UUID;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * What staff asked for on the forum.
 *
 * @param id the punishment's own ID in its source
 * @param player who was punished
 * @param expected the values staff saw, for the parts in {@code changes}; empty for a lift, like {@code changes}
 * @param operatorName the staff member's forum name
 * @param operator their linked Minecraft account, or null when they have none
 */
public record ActionRequest(long id, @NotNull PunishmentType type, @NotNull UUID player, @NotNull Kind kind,
                            @NotNull Edit expected, @NotNull Edit changes, @NotNull String operatorName,
                            @Nullable UUID operator) {

    /** What to do with the punishment. */
    public enum Kind {
        LIFT, CHANGE
    }
}
