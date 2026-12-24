package com.minecraftcitiesnetwork.craftlink.vote;

import java.time.Instant;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * A vote the forum doesn't have yet. It never holds the voter's IP address.
 *
 * @param id made by this server, so that the forum counts a vote sent twice only once
 * @param typedName the name typed on the vote site
 * @param player null until the name has been looked up
 * @param playerName the name to send, null until then too
 */
public record PendingVote(@NotNull UUID id, @NotNull String typedName, @NotNull String site, @NotNull Instant votedAt,
                          @Nullable UUID player, @Nullable String playerName) {

    @NotNull PendingVote by(@NotNull UUID foundPlayer, @NotNull String foundName) {
        return new PendingVote(this.id, this.typedName, this.site, this.votedAt, foundPlayer, foundName);
    }
}
