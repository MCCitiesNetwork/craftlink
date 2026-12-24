package com.minecraftcitiesnetwork.craftlink.punishment;

import java.time.Instant;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * A punishment the forum holds as open: neither lifted nor past its end, and not a kick.
 *
 * @param endsAt null when permanent
 */
public record OpenPunishment(long id, @NotNull PunishmentType type, @NotNull String reason, @Nullable Instant endsAt) {
}
