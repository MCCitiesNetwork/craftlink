package com.minecraftcitiesnetwork.craftlink.paper.groups;

import java.util.UUID;
import java.util.function.Consumer;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.jetbrains.annotations.NotNull;

/**
 * Marks players whose groups should be reported: on join here, and (wired in the plugin class) on
 * LuckPerms node changes made on this server.
 */
public final class GroupChangeListener implements Listener {

    private final Consumer<UUID> markChanged;

    public GroupChangeListener(@NotNull Consumer<UUID> markChanged) {
        this.markChanged = markChanged;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(@NotNull PlayerJoinEvent event) {
        onChange(event.getPlayer().getUniqueId());
    }

    /** Called with plain values so a test needs no event. */
    public void onChange(@NotNull UUID player) {
        this.markChanged.accept(player);
    }
}
