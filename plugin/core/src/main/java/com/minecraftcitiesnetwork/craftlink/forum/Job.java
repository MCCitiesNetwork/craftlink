package com.minecraftcitiesnetwork.craftlink.forum;

import com.google.gson.JsonObject;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;

/** A unit of work the forum queued for a game server. The payload's fields depend on the type. */
public record Job(long id, @NotNull String type, @NotNull UUID player, @NotNull String playerName,
                  @NotNull JsonObject payload) {
}
