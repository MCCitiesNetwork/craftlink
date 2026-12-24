package com.minecraftcitiesnetwork.craftlink.punishment;

import java.util.List;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * A page of a source's history.
 *
 * @param records those that can be sent, which leaves out punishments on an address alone
 * @param last the last punishment read, sendable or not; null when nothing was read
 * @param end whether history has no more
 */
public record HistoryPage(@NotNull List<PunishmentRecord> records, @Nullable HistoryCursor last, boolean end) {
}
