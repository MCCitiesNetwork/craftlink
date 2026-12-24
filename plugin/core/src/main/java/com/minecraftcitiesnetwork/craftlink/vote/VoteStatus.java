package com.minecraftcitiesnetwork.craftlink.vote;

import java.time.Instant;
import org.jetbrains.annotations.Nullable;

/**
 * Where votes stand, for /craftlink status.
 *
 * @param waiting how many the forum doesn't have yet
 * @param lastReceived when the last vote came, or null when none ever did
 */
public record VoteStatus(int waiting, @Nullable Instant lastReceived) {
}
