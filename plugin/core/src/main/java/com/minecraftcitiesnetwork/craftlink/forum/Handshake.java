package com.minecraftcitiesnetwork.craftlink.forum;

import org.jetbrains.annotations.NotNull;

/**
 * The forum's reply to a handshake: its API version, this server's name (its API key's title),
 * whether it takes batches of group reports and job reports, and whether it takes punishments.
 */
public record Handshake(int apiVersion, @NotNull String serverName, boolean batch, boolean punishments) {
}
