package com.minecraftcitiesnetwork.craftlink.punishment;

import com.minecraftcitiesnetwork.craftlink.Outage;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Where punishments come from. Called on the CraftLink thread; each call waits at most 10 seconds,
 * then throws {@link Unavailable}. Records come without {@code lifted}: the sync works that out.
 */
public interface PunishmentSource {

    /** The source's name in the API. */
    @NotNull String id();

    /** The next page after the cursor, oldest first by start and then ID, without the cursor's own punishment. */
    @NotNull HistoryPage historyAfter(@Nullable HistoryCursor cursor, int limit);

    /** The punishments in force now. */
    @NotNull List<PunishmentRecord> active();

    /** Those of these IDs still in history. */
    @NotNull Map<Long, PunishmentRecord> find(@NotNull Collection<Long> ids);

    /** The player's latest mutes from history, newest first. */
    @NotNull List<PunishmentRecord> recentMutes(@NotNull UUID player, int limit);

    /** Names known now or soon; a slow or unknown one is left out. Never throws {@link Unavailable}. */
    @NotNull Map<UUID, String> names(@NotNull Set<UUID> players);

    /** The source can't answer right now. */
    final class Unavailable extends Outage {

        public Unavailable(@NotNull String message, @NotNull Throwable cause) {
            super(message, cause);
        }
    }
}
