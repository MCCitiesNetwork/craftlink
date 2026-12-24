package com.minecraftcitiesnetwork.craftlink.deportation;

import com.minecraftcitiesnetwork.craftlink.paper.CraftLinkPlugin;
import com.minecraftcitiesnetwork.craftlink.punishment.DeportationActor;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentRegistry;
import com.minecraftcitiesnetwork.deportation.api.Deportation;
import com.minecraftcitiesnetwork.deportation.api.DeportationApi;
import com.minecraftcitiesnetwork.deportation.api.event.PlayerDeportedEvent;
import com.minecraftcitiesnetwork.deportation.api.event.PlayerUndeportedEvent;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.logging.Logger;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Connects CraftLink to Deportation. The entry class touches only this class, so that it loads without Deportation.
 * Connecting needs a server, so that is verified by hand.
 */
final class DeportationBinding {

    private DeportationBinding() {
    }

    /** Starts recognising deportations, and lets staff lift and change them. The result stops it. */
    static @NotNull Runnable connect(@NotNull CraftLinkPlugin plugin) {
        DeportationApi deportations = plugin.getServer().getServicesManager().load(DeportationApi.class);
        if (deportations == null) {
            throw new IllegalStateException("Deportation is enabled but doesn't offer its API; update it to 2.2.2 or later");
        }
        PunishmentRegistry registry = plugin.punishments();
        DeportationLabeller labeller = new DeportationLabeller(deportations, Clock.systemUTC());
        DeportationActor actor = actor(
                () -> DeportationActionsActor.find(plugin.getServer().getServicesManager(), deportations), plugin.getLogger());
        Listener events = new DeportationListener(registry);
        plugin.getServer().getPluginManager().registerEvents(events, plugin);
        // Last, so that a failure above leaves nothing behind that the sync would call.
        registry.labeller(labeller);
        registry.deportationActor(actor);
        return () -> {
            HandlerList.unregisterAll(events);
            registry.deportationActor(null);
            registry.labeller(null);
        };
    }

    /** Null, with a line in the log, when Deportation can't lift or change deportations for others. */
    static @Nullable DeportationActor actor(@NotNull Supplier<@Nullable DeportationActor> find, @NotNull Logger logger) {
        DeportationActor actor;
        try {
            actor = find.get();
        } catch (LinkageError older) {
            actor = null;
        }
        if (actor == null) {
            logger.warning("Staff can't lift or change deportations from the forum; update Deportation to 2.3.0 or later.");
        }
        return actor;
    }

    /** Called on the main thread; only adds to the registry's list, which the next cycle empties. */
    private static final class DeportationListener implements Listener {

        private final PunishmentRegistry registry;

        DeportationListener(@NotNull PunishmentRegistry registry) {
            this.registry = registry;
        }

        @EventHandler
        public void onDeported(@NotNull PlayerDeportedEvent event) {
            this.registry.deported(event.deportation().player());
        }

        @EventHandler
        public void onUndeported(@NotNull PlayerUndeportedEvent event) {
            UUID operator = event.operator();
            // Null for the console and for one that ran out. The regular sync brings those, without a name.
            if (operator != null) {
                Deportation ended = event.previous();
                this.registry.released(ended.player(), operator, Instant.now(), ended.reason(), ended.releaseAt());
            }
        }
    }
}
