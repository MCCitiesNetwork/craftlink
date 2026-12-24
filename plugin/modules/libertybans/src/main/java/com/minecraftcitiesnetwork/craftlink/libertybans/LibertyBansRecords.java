package com.minecraftcitiesnetwork.craftlink.libertybans;

import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentRecord;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentType;
import java.util.Optional;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import space.arim.libertybans.api.CompositeVictim;
import space.arim.libertybans.api.Operator;
import space.arim.libertybans.api.PlayerOperator;
import space.arim.libertybans.api.PlayerVictim;
import space.arim.libertybans.api.Victim;
import space.arim.libertybans.api.punish.Punishment;

/** Turns LibertyBans' punishments into CraftLink's. */
final class LibertyBansRecords {

    /** How the forum knows the console, which has no UUID. */
    static final String CONSOLE = "Console";

    private LibertyBansRecords() {
    }

    /** Empty for a punishment on an address alone. Never holds an address. */
    static @NotNull Optional<PunishmentRecord> toRecord(@NotNull Punishment punishment) {
        Victim victim = punishment.getVictim();
        UUID player = player(victim);
        if (player == null) {
            return Optional.empty();
        }
        UUID staff = uuid(punishment.getOperator());
        return Optional.of(new PunishmentRecord(punishment.getIdentifier(), type(punishment.getType()), player, null,
                punishment.getReason(), staff, consoleName(staff), punishment.getStartDate(),
                punishment.isPermanent() ? null : punishment.getEndDate(), false, null, null, null,
                victim instanceof PlayerVictim));
    }

    /** Null for the console. */
    static @Nullable UUID uuid(@NotNull Operator operator) {
        return operator instanceof PlayerOperator player ? player.getUUID() : null;
    }

    /** The console's name, or null for a player, whose name is looked up later. */
    static @Nullable String consoleName(@Nullable UUID operator) {
        return operator == null ? CONSOLE : null;
    }

    private static @Nullable UUID player(@NotNull Victim victim) {
        if (victim instanceof PlayerVictim player) {
            return player.getUUID();
        }
        // The wildcard stands for no player in particular, so only the address says who is meant.
        if (victim instanceof CompositeVictim both && !both.getUUID().equals(CompositeVictim.WILDCARD_UUID)) {
            return both.getUUID();
        }
        return null;
    }

    private static @NotNull PunishmentType type(@NotNull space.arim.libertybans.api.PunishmentType type) {
        return switch (type) {
            case BAN -> PunishmentType.BAN;
            case MUTE -> PunishmentType.MUTE;
            case WARN -> PunishmentType.WARN;
            case KICK -> PunishmentType.KICK;
        };
    }
}
