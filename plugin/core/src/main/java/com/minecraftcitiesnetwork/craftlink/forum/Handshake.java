package com.minecraftcitiesnetwork.craftlink.forum;

import org.jetbrains.annotations.NotNull;

/** The forum's reply to a handshake: its API version, its add-on version, and this server's name. */
public record Handshake(int apiVersion, @NotNull String addonVersion, @NotNull String serverName) {
}
