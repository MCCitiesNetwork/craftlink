package com.minecraftcitiesnetwork.craftlink.forum;

import org.jetbrains.annotations.NotNull;

/** The forum's reply to a handshake: its API version, and this server's name (its API key's title). */
public record Handshake(int apiVersion, @NotNull String serverName) {
}
