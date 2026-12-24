package com.minecraftcitiesnetwork.craftlink.forum;

import com.minecraftcitiesnetwork.craftlink.punishment.OpenPunishment;
import java.util.List;
import org.jetbrains.annotations.NotNull;

/**
 * A page of the punishments the forum holds as open, by ID.
 *
 * @param more whether another page follows
 */
public record OpenPunishmentPage(@NotNull List<OpenPunishment> punishments, boolean more) {
}
