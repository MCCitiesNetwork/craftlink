package com.minecraftcitiesnetwork.craftlink.punishment;

import java.time.Instant;
import org.jetbrains.annotations.Nullable;

/**
 * When a punishment ends.
 *
 * @param at null when permanent
 */
public record End(@Nullable Instant at) {
}
