package com.minecraftcitiesnetwork.craftlink.forum;

import org.jetbrains.annotations.NotNull;

/**
 * The forum's reply to a handshake: its API version, this server's name (its API key's title),
 * whether it takes batches of group reports and job reports, whether it takes punishments, whether it
 * hands out staff actions, whether it can answer for a banned player, and whether it takes votes. That it
 * can answer for a banned player says nothing about whether appeals are turned on.
 */
public record Handshake(int apiVersion, @NotNull String serverName, boolean batch, boolean punishments,
                        boolean actions, boolean appeals, boolean votes) {
}
