package com.minecraftcitiesnetwork.craftlink.api.event;

import java.util.UUID;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/** A Minecraft account was linked to a forum account. */
public final class PlayerLinkedEvent extends AccountLinkEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    public PlayerLinkedEvent(@NotNull UUID player, @NotNull String playerName, int forumUserId,
                             @NotNull String forumUsername) {
        super(player, playerName, forumUserId, forumUsername);
    }

    public static @NotNull HandlerList getHandlerList() {
        return HANDLERS;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }
}
