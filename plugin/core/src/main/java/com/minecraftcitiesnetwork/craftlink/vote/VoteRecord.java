package com.minecraftcitiesnetwork.craftlink.vote;

import java.time.Instant;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;

/** A vote as the forum is told about it. The voter's IP address isn't part of it. */
public record VoteRecord(@NotNull UUID id, @NotNull UUID player, @NotNull String name, @NotNull String site,
                         @NotNull Instant votedAt) {
}
