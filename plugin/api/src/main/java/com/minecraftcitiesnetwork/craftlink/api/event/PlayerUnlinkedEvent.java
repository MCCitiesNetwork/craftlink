package com.minecraftcitiesnetwork.craftlink.api.event;

import java.util.UUID;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/**
 * Fired on the main thread when a Minecraft account was unlinked from a forum account. It fires on
 * the one game server that handled the forum's job, not on every server.
 */
public final class PlayerUnlinkedEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final UUID player;
    private final String playerName;
    private final int forumUserId;
    private final String forumUsername;

    public PlayerUnlinkedEvent(@NotNull UUID player, @NotNull String playerName, int forumUserId,
                             @NotNull String forumUsername) {
        this.player = player;
        this.playerName = playerName;
        this.forumUserId = forumUserId;
        this.forumUsername = forumUsername;
    }

    public static @NotNull HandlerList getHandlerList() {
        return HANDLERS;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    /** The Minecraft account's UUID. */
    public @NotNull UUID player() {
        return this.player;
    }

    /** The Minecraft name the forum knows for this account. */
    public @NotNull String playerName() {
        return this.playerName;
    }

    public int forumUserId() {
        return this.forumUserId;
    }

    public @NotNull String forumUsername() {
        return this.forumUsername;
    }
}
