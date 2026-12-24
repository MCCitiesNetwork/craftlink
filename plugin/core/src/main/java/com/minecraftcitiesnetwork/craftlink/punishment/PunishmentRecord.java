package com.minecraftcitiesnetwork.craftlink.punishment;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * One punishment, as it is sent to the forum.
 *
 * @param id the source's own ID
 * @param name null when not known, like the staff and lifted details
 * @param staffName {@code Console} with a null {@code staff} for the console, like {@code liftedByName}
 * @param endsAt null when permanent
 * @param playerOnly given to exactly this player, not to an address as well; never sent to the forum
 */
public record PunishmentRecord(long id, @NotNull PunishmentType type, @NotNull UUID player, @Nullable String name,
                               @NotNull String reason, @Nullable UUID staff, @Nullable String staffName,
                               @NotNull Instant startedAt, @Nullable Instant endsAt, boolean lifted,
                               @Nullable Instant liftedAt, @Nullable UUID liftedBy, @Nullable String liftedByName,
                               boolean playerOnly) {

    /** This punishment, lifted. What isn't known about it is null. */
    public @NotNull PunishmentRecord asLifted(@Nullable Instant at, @Nullable UUID by, @Nullable String byName) {
        return new PunishmentRecord(this.id, this.type, this.player, this.name, this.reason, this.staff, this.staffName,
                this.startedAt, this.endsAt, true, at, by, byName, this.playerOnly);
    }

    /** This punishment as a deportation, with the reason and end the deportation has. */
    public @NotNull PunishmentRecord asDeportation(@NotNull String deportationReason, @Nullable Instant deportationEnd) {
        return new PunishmentRecord(this.id, PunishmentType.DEPORTATION, this.player, this.name, deportationReason,
                this.staff, this.staffName, this.startedAt, deportationEnd, this.lifted, this.liftedAt, this.liftedBy,
                this.liftedByName, this.playerOnly);
    }

    /** Fills in names that aren't set yet. */
    public @NotNull PunishmentRecord withNames(@NotNull Map<UUID, String> names) {
        return new PunishmentRecord(this.id, this.type, this.player, nameOf(this.player, this.name, names), this.reason,
                this.staff, nameOf(this.staff, this.staffName, names), this.startedAt, this.endsAt, this.lifted,
                this.liftedAt, this.liftedBy, nameOf(this.liftedBy, this.liftedByName, names), this.playerOnly);
    }

    /** Neither lifted nor past its end, and not a kick. */
    public boolean open(@NotNull Instant now) {
        return this.type != PunishmentType.KICK && !this.lifted && (this.endsAt == null || this.endsAt.isAfter(now));
    }

    private static @Nullable String nameOf(@Nullable UUID who, @Nullable String known, @NotNull Map<UUID, String> names) {
        return known != null || who == null ? known : names.get(who);
    }
}
