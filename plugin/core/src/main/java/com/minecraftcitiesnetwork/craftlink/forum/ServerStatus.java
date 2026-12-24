package com.minecraftcitiesnetwork.craftlink.forum;

import java.util.Set;
import org.jetbrains.annotations.NotNull;

/**
 * What this server reports to the forum about itself.
 *
 * @param actions the staff actions it can carry out now, as in {@code PunishmentRegistry.actions()}
 */
public record ServerStatus(int playersOnline, int playersMax, @NotNull Set<String> actions) {
}
