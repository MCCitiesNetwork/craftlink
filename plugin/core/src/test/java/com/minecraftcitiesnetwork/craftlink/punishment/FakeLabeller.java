package com.minecraftcitiesnetwork.craftlink.punishment;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;

/** Recognises a deportation as the Deportation module does: by its wording, or because its player is deported now. */
final class FakeLabeller implements PunishmentLabeller {

    static final String PREFIX = "Deportation: ";

    final Set<UUID> deportedNow = new HashSet<>();

    @Override
    public @NotNull String label() {
        return "deportation";
    }

    @Override
    public @NotNull PunishmentRecord label(@NotNull PunishmentRecord record, boolean active) {
        if (record.type() != PunishmentType.MUTE) {
            return record;
        }
        if (record.reason().startsWith(PREFIX)) {
            return record.asDeportation(record.reason().substring(PREFIX.length()), record.endsAt());
        }
        return active && this.deportedNow.contains(record.player()) ? record.asDeportation("Deported now", record.endsAt()) : record;
    }
}
