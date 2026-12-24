package com.minecraftcitiesnetwork.craftlink.deportation;

import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentLabeller;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentRecord;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentType;
import com.minecraftcitiesnetwork.deportation.api.Deportation;
import com.minecraftcitiesnetwork.deportation.api.DeportationApi;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;

/** Recognises the mutes that are deportations. Called on the CraftLink thread; Deportation answers from memory on any thread. */
final class DeportationLabeller implements PunishmentLabeller {

    private static final Duration END_MARGIN = Duration.ofSeconds(2);
    private static final Duration NEWS_MARGIN = Duration.ofMinutes(1);

    private final DeportationApi deportations;
    private final Clock clock;

    DeportationLabeller(@NotNull DeportationApi deportations, @NotNull Clock clock) {
        this.deportations = deportations;
        this.clock = clock;
    }

    @Override
    public @NotNull String label() {
        return "deportation";
    }

    @Override
    public @NotNull PunishmentRecord label(@NotNull PunishmentRecord record, boolean active) {
        if (record.type() != PunishmentType.MUTE) {
            return record;
        }
        Optional<String> typed = DeportationReason.parse(record.reason());
        // Only an active mute can belong to the current deportation: a past one keeps its own details. Without the
        // wording, a mute that is also on an address is one that staff gave, which Deportation leaves alone.
        if (active && (typed.isPresent() || record.playerOnly())) {
            Optional<Deportation> current = this.deportations.deportation(record.player());
            if (current.isPresent() && (typed.isPresent() || reworded(record, current.get()))) {
                return record.asDeportation(current.get().reason(), current.get().releaseAt());
            }
        }
        return typed.map(reason -> record.asDeportation(reason, record.endsAt())).orElse(record);
    }

    @Override
    public boolean hasOne(@NotNull UUID player) {
        return this.deportations.isDeported(player);
    }

    /**
     * Tells a deportation's mute that staff reworded from one that staff gave. Other servers learn of a release a few
     * seconds late, so a mute given right after it finds the player still deported here.
     */
    private boolean reworded(@NotNull PunishmentRecord mute, @NotNull Deportation current) {
        Instant muteEnd = mute.endsAt();
        Instant release = current.releaseAt();
        // Deportation words its own mutes, so one without the wording that has only just started isn't its.
        return mute.startedAt().isBefore(this.clock.instant().minus(NEWS_MARGIN)) && (muteEnd == null || release == null ? muteEnd == release
                : Duration.between(muteEnd, release).abs().compareTo(END_MARGIN) <= 0);
    }
}
