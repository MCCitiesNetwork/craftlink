package com.minecraftcitiesnetwork.craftlink.libertybans;

import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentRecord;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentRegistry;
import java.net.InetAddress;
import java.time.Clock;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import org.jetbrains.annotations.NotNull;
import space.arim.libertybans.api.LibertyBans;
import space.arim.libertybans.api.event.PostPardonEvent;
import space.arim.libertybans.api.event.PostPunishEvent;
import space.arim.omnibus.Omnibus;
import space.arim.omnibus.OmnibusProvider;
import space.arim.omnibus.events.EventBus;
import space.arim.omnibus.events.ListenerPriorities;
import space.arim.omnibus.events.RegisteredListener;

/**
 * Connects LibertyBans to CraftLink. The only class the module's entry class touches: LibertyBans' types are
 * named here and in the classes behind it, so the entry class loads without LibertyBans.
 */
final class LibertyBansBinding {

    private LibertyBansBinding() {
    }

    /**
     * Supplies LibertyBans' punishments to the registry, and lets staff lift and change them.
     *
     * @return disconnects again
     * @throws IllegalStateException when LibertyBans is enabled but didn't start
     */
    static @NotNull Runnable connect(@NotNull PunishmentRegistry registry) {
        return connect(registry, OmnibusProvider.getOmnibus());
    }

    static @NotNull Runnable connect(@NotNull PunishmentRegistry registry, @NotNull Omnibus omnibus) {
        LibertyBans libertyBans = libertyBans(omnibus);
        Runnable stopListening = listen(omnibus.getEventBus(), Clock.systemUTC(), registry::changed);
        registry.source(new LibertyBansSource(libertyBans));
        registry.punishmentActor(new LibertyBansActor(libertyBans));
        return () -> {
            stopListening.run();
            registry.punishmentActor(null);
            registry.source(null);
        };
    }

    /**
     * Tells whether a ban that keeps a login out was given to that player. It waits for LibertyBans, on any thread.
     *
     * @throws IllegalStateException when LibertyBans is enabled but didn't start
     */
    static @NotNull BiPredicate<UUID, InetAddress> ownBan() {
        return new OwnBan(libertyBans(OmnibusProvider.getOmnibus()));
    }

    private static @NotNull LibertyBans libertyBans(@NotNull Omnibus omnibus) {
        return omnibus.getRegistry().getProvider(LibertyBans.class).orElseThrow(
                () -> new IllegalStateException("LibertyBans is enabled but hasn't started. See its errors above."));
    }

    /**
     * Reports each punishment given or lifted by a command on this server. LibertyBans calls the listeners
     * on its own threads, so {@code changed} must be thread-safe.
     *
     * @return stops listening
     */
    static @NotNull Runnable listen(@NotNull EventBus events, @NotNull Clock clock,
                                    @NotNull Consumer<PunishmentRecord> changed) {
        RegisteredListener punished = events.registerListener(PostPunishEvent.class, ListenerPriorities.NORMAL,
                event -> LibertyBansRecords.toRecord(event.getPunishment()).ifPresent(changed));
        RegisteredListener pardoned = events.registerListener(PostPardonEvent.class, ListenerPriorities.NORMAL, event -> {
            UUID by = LibertyBansRecords.uuid(event.getOperator());
            LibertyBansRecords.toRecord(event.getPunishment())
                    .map(record -> record.asLifted(clock.instant(), by, LibertyBansRecords.consoleName(by)))
                    .ifPresent(changed);
        });
        return () -> {
            events.unregisterListener(punished);
            events.unregisterListener(pardoned);
        };
    }
}
