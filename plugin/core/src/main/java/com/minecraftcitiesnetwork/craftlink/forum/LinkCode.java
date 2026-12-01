package com.minecraftcitiesnetwork.craftlink.forum;

import org.jetbrains.annotations.NotNull;

/** A one-time link a player opens to link their account. {@code expiresAt} is a Unix time. */
public record LinkCode(@NotNull String url, long expiresAt) {
}
