package com.minecraftcitiesnetwork.craftlink.deportation;

import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentLabeller;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentRecord;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentType;
import com.minecraftcitiesnetwork.deportation.api.Deportation;
import com.minecraftcitiesnetwork.deportation.api.DeportationApi;
import java.util.Optional;
import org.jetbrains.annotations.NotNull;

/** Recognises the mutes that are deportations. Called on the CraftLink thread; Deportation answers from memory on any thread. */
final class DeportationLabeller implements PunishmentLabeller {

    private final DeportationApi deportations;

    DeportationLabeller(@NotNull DeportationApi deportations) {
        this.deportations = deportations;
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
            if (current.isPresent()) {
                return record.asDeportation(current.get().reason(), current.get().releaseAt());
            }
        }
        return typed.map(reason -> record.asDeportation(reason, record.endsAt())).orElse(record);
    }
}
