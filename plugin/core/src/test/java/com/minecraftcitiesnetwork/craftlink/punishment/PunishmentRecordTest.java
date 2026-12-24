package com.minecraftcitiesnetwork.craftlink.punishment;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class PunishmentRecordTest {

    private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");
    private static final UUID PLAYER = UUID.randomUUID();
    private static final UUID STAFF = UUID.randomUUID();
    private static final UUID LIFTER = UUID.randomUUID();

    @Test
    void aPunishmentIsOpenUntilItsEnd() {
        Assertions.assertTrue(record(PunishmentType.BAN, null).open(NOW));
        Assertions.assertTrue(record(PunishmentType.BAN, NOW.plusSeconds(1)).open(NOW));
        Assertions.assertFalse(record(PunishmentType.BAN, NOW).open(NOW));
    }

    @Test
    void aLiftedPunishmentAndAKickAreNotOpen() {
        Assertions.assertFalse(record(PunishmentType.BAN, null).asLifted(NOW, null, null).open(NOW));
        Assertions.assertFalse(record(PunishmentType.KICK, null).open(NOW));
    }

    @Test
    void onlyMissingNamesAreFilledIn() {
        PunishmentRecord record = new PunishmentRecord(1, PunishmentType.BAN, PLAYER, "Known", "", STAFF, null, NOW, null,
                false, null, null, null, true).asLifted(NOW, LIFTER, null);

        PunishmentRecord named = record.withNames(Map.of(PLAYER, "Other", STAFF, "Staff", LIFTER, "Lifter"));

        Assertions.assertEquals("Known", named.name());
        Assertions.assertEquals("Staff", named.staffName());
        Assertions.assertEquals("Lifter", named.liftedByName());
        Assertions.assertNull(record.withNames(Map.of()).staffName());
    }

    @Test
    void aConsoleKeepsItsNameWithoutAUuid() {
        PunishmentRecord record = record(PunishmentType.BAN, null).asLifted(NOW, null, "Console").withNames(Map.of(PLAYER, "Name"));

        Assertions.assertEquals("Console", record.liftedByName());
        Assertions.assertNull(record.staffName());
    }

    @Test
    void aDeportationTakesItsReasonAndEndAndKeepsTheRest() {
        PunishmentRecord mute = record(PunishmentType.MUTE, null);

        PunishmentRecord deportation = mute.asDeportation("Alt", NOW);

        Assertions.assertEquals(new PunishmentRecord(1, PunishmentType.DEPORTATION, PLAYER, null, "Alt", null, null, NOW, NOW,
                false, null, null, null, true), deportation);
    }

    private static @NotNull PunishmentRecord record(@NotNull PunishmentType type, @Nullable Instant endsAt) {
        return new PunishmentRecord(1, type, PLAYER, null, "Griefing", null, null, NOW, endsAt, false, null, null, null, true);
    }
}
