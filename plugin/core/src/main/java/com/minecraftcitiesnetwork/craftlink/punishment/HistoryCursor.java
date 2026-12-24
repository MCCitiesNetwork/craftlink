package com.minecraftcitiesnetwork.craftlink.punishment;

import java.time.Instant;
import org.jetbrains.annotations.NotNull;

/** The last punishment read from history. History is ordered by start, then ID. */
public record HistoryCursor(@NotNull Instant startedAt, long id) {
}
