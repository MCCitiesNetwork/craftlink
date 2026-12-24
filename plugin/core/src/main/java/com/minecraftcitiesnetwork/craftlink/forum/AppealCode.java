package com.minecraftcitiesnetwork.craftlink.forum;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * What a banned player needs to appeal.
 *
 * @param url the forum's Appeals page
 * @param code what the player enters there, or null when they are linked already, so logging in is enough
 */
public record AppealCode(@NotNull String url, @Nullable String code) {
}
