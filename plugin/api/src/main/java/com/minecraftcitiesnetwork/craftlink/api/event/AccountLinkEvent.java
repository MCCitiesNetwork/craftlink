package com.minecraftcitiesnetwork.craftlink.api.event;

import java.util.UUID;
import org.bukkit.event.Event;
import org.jetbrains.annotations.NotNull;

/**
 * A Minecraft account's link to a forum account changed. Fired on the main thread, on the one game
 * server that handled the forum's job, not on every server. Listen for a subclass.
 */
public abstract class AccountLinkEvent extends Event {

    private final UUID player;
    private final String playerName;
    private final int forumUserId;
    private final String forumUsername;

    protected AccountLinkEvent(@NotNull UUID player, @NotNull String playerName, int forumUserId,
                               @NotNull String forumUsername) {
        this.player = player;
        this.playerName = playerName;
        this.forumUserId = forumUserId;
        this.forumUsername = forumUsername;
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
