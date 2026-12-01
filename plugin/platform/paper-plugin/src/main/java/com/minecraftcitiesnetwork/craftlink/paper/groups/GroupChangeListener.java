package com.minecraftcitiesnetwork.craftlink.paper.groups;

import java.util.UUID;
import java.util.function.BiConsumer;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.jetbrains.annotations.NotNull;

/**
 * Marks joining players so their groups are reported, with the name they joined under: the one name
 * the server knows for certain. LuckPerms node changes are marked in the plugin class.
 */
public final class GroupChangeListener implements Listener {

    private final BiConsumer<UUID, String> mark;

    public GroupChangeListener(@NotNull BiConsumer<UUID, String> mark) {
        this.mark = mark;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(@NotNull PlayerJoinEvent event) {
        this.mark.accept(event.getPlayer().getUniqueId(), event.getPlayer().getName());
    }
}
