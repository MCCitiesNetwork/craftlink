package com.minecraftcitiesnetwork.craftlink.forum;

import com.minecraftcitiesnetwork.craftlink.punishment.HistoryCursor;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentRecord;
import java.util.List;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * What one request sends. Only the server holding the lease may send anything but punishments, and
 * the forum refuses a batch with nothing in it.
 *
 * @param removed IDs that are gone from the source's history
 * @param cursor the last punishment read from history, whether or not it was one to send
 * @param historyEnd whether the read reached the end of history
 */
public record PunishmentBatch(@NotNull List<PunishmentRecord> punishments, @NotNull List<Long> removed,
                              @Nullable HistoryCursor cursor, boolean historyEnd) {
}
