package com.minecraftcitiesnetwork.craftlink.punishment;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Thread-safe. Modules add what they offer, and report events; the sync empties the events each cycle. */
public final class PunishmentRegistry {

    private @Nullable PunishmentSource source;
    private @Nullable PunishmentLabeller labeller;
    private @Nullable PunishmentActor punishmentActor;
    private @Nullable DeportationActor deportationActor;
    private final Map<Long, PunishmentRecord> changed = new LinkedHashMap<>();
    private final List<DeportationEvent> deportationEvents = new ArrayList<>();

    /** @param source null removes it */
    public synchronized void source(@Nullable PunishmentSource source) {
        this.source = source;
    }

    /** @param labeller null removes it */
    public synchronized void labeller(@Nullable PunishmentLabeller labeller) {
        this.labeller = labeller;
    }

    /** @param actor null removes it */
    public synchronized void punishmentActor(@Nullable PunishmentActor actor) {
        this.punishmentActor = actor;
    }

    /** @param actor null removes it */
    public synchronized void deportationActor(@Nullable DeportationActor actor) {
        this.deportationActor = actor;
    }

    /**
     * The staff actions that can be carried out now, by their names in the API. A deportation also
     * needs the punishment actor, because its mute is one of the source's punishments.
     */
    public synchronized @NotNull Set<String> actions() {
        Set<String> actions = new LinkedHashSet<>();
        if (this.punishmentActor != null) {
            actions.add("punishment");
            if (this.deportationActor != null) {
                actions.add("deportation");
            }
        }
        return actions;
    }

    /** Reports a new or lifted punishment. A later report of the same ID replaces the earlier. */
    public synchronized void changed(@NotNull PunishmentRecord record) {
        this.changed.put(record.id(), record);
    }

    public synchronized void deported(@NotNull UUID player) {
        this.deportationEvents.add(new Deported(player));
    }

    /**
     * @param by who ended the player's deportation
     * @param reason the deportation's, as staff typed it
     * @param endsAt when it would have ended, or null when it was permanent
     */
    public synchronized void released(@NotNull UUID player, @NotNull UUID by, @NotNull Instant at, @NotNull String reason,
                                      @Nullable Instant endsAt) {
        this.deportationEvents.add(new Released(player, by, at, reason, endsAt));
    }

    /** Whether something recognises punishments that nothing supplies. */
    public synchronized boolean labellerWithoutSource() {
        return this.labeller != null && this.source == null;
    }

    synchronized @Nullable PunishmentSource source() {
        return this.source;
    }

    synchronized @Nullable PunishmentLabeller labeller() {
        return this.labeller;
    }

    synchronized @Nullable PunishmentActor punishmentActor() {
        return this.punishmentActor;
    }

    synchronized @Nullable DeportationActor deportationActor() {
        return this.deportationActor;
    }

    /** Empties the reported punishments. */
    synchronized @NotNull List<PunishmentRecord> takeChanged() {
        List<PunishmentRecord> taken = List.copyOf(this.changed.values());
        this.changed.clear();
        return taken;
    }

    /** Empties the deportation events, oldest first. */
    synchronized @NotNull List<DeportationEvent> takeDeportationEvents() {
        List<DeportationEvent> taken = List.copyOf(this.deportationEvents);
        this.deportationEvents.clear();
        return taken;
    }

    /** Something that happened to a player, whose mute the sync still has to find. */
    sealed interface DeportationEvent {

        @NotNull UUID player();
    }

    record Deported(@NotNull UUID player) implements DeportationEvent {
    }

    record Released(@NotNull UUID player, @NotNull UUID by, @NotNull Instant at, @NotNull String reason,
                    @Nullable Instant endsAt) implements DeportationEvent {
    }
}
