package com.minecraftcitiesnetwork.craftlink.paper.groups;

import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.event.node.NodeMutateEvent;
import net.luckperms.api.model.user.User;
import net.luckperms.api.node.Node;
import net.luckperms.api.node.NodeType;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

/**
 * Marks players whose groups should be reported: on join, with the name they joined under (the one
 * name the server knows for certain), and when their group membership changes in LuckPerms.
 */
public final class GroupChangeListener implements Listener {

    private final BiConsumer<UUID, String> mark;

    public GroupChangeListener(@NotNull BiConsumer<UUID, String> mark) {
        this.mark = mark;
    }

    /**
     * Listens for LuckPerms changes. The event fires only on the server where the change was made, so
     * one server reports it. Only group membership changes what is reported; permissions and meta don't.
     */
    public void subscribe(@NotNull LuckPerms luckPerms, @NotNull Plugin plugin) {
        luckPerms.getEventBus().subscribe(plugin, NodeMutateEvent.class, event -> {
            if (event.isUser() && groupsChanged(event.getDataBefore(), event.getDataAfter())) {
                this.mark.accept(((User) event.getTarget()).getUniqueId(), null);
            }
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(@NotNull PlayerJoinEvent event) {
        this.mark.accept(event.getPlayer().getUniqueId(), event.getPlayer().getName());
    }

    /** Whether the group (inheritance) nodes differ between these two sets of a user's nodes. */
    static boolean groupsChanged(@NotNull Set<Node> before, @NotNull Set<Node> after) {
        return !groups(before).equals(groups(after));
    }

    private static @NotNull Set<Node> groups(@NotNull Set<Node> nodes) {
        return nodes.stream().filter(NodeType.INHERITANCE::matches).collect(Collectors.toSet());
    }
}
