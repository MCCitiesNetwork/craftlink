package com.minecraftcitiesnetwork.craftlink.forum;

import org.jetbrains.annotations.NotNull;

/** What this server reports for the forum's status widget. */
public record ServerStatus(int playersOnline, int playersMax, @NotNull String version) {
}
