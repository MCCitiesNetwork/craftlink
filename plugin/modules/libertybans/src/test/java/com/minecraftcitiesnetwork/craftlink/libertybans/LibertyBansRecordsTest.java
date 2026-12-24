package com.minecraftcitiesnetwork.craftlink.libertybans;

import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentRecord;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentType;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import space.arim.libertybans.api.AddressVictim;
import space.arim.libertybans.api.CompositeVictim;
import space.arim.libertybans.api.NetworkAddress;
import space.arim.libertybans.api.PlayerOperator;
import space.arim.libertybans.api.punish.Punishment;

class LibertyBansRecordsTest {

    private static final UUID NOTCH = FakePunishment.NOTCH;
    private static final UUID JEB = UUID.fromString("853c80ef-3c37-49fd-aa49-938b674adae6");
    private static final NetworkAddress ADDRESS = NetworkAddress.of(new byte[] {(byte) 203, 0, 113, 7});

    private static @NotNull PunishmentRecord recordOf(@NotNull Punishment punishment) {
        return LibertyBansRecords.toRecord(punishment).orElseThrow();
    }

    @Test
    void anAddressNeverReachesARecord() {
        FakePunishment ban = FakePunishment.ban(1);

        Assertions.assertEquals(Optional.empty(), LibertyBansRecords.toRecord(ban.victim(AddressVictim.of(ADDRESS))));
        Assertions.assertEquals(Optional.empty(), LibertyBansRecords.toRecord(
                ban.victim(CompositeVictim.of(CompositeVictim.WILDCARD_UUID, ADDRESS))));
        PunishmentRecord both = recordOf(ban.victim(CompositeVictim.of(NOTCH, ADDRESS)));
        Assertions.assertEquals(NOTCH, both.player());
        Assertions.assertFalse(both.toString().contains("203"));
    }

    @Test
    void onlyAPunishmentOnThePlayerAloneIsPlayerOnly() {
        Assertions.assertTrue(recordOf(FakePunishment.ban(1)).playerOnly());
        Assertions.assertFalse(recordOf(FakePunishment.ban(1).victim(CompositeVictim.of(NOTCH, ADDRESS))).playerOnly());
    }

    @Test
    void everyTypeHasItsOwn() {
        Map<space.arim.libertybans.api.PunishmentType, PunishmentType> types = Map.of(
                space.arim.libertybans.api.PunishmentType.BAN, PunishmentType.BAN,
                space.arim.libertybans.api.PunishmentType.MUTE, PunishmentType.MUTE,
                space.arim.libertybans.api.PunishmentType.WARN, PunishmentType.WARN,
                space.arim.libertybans.api.PunishmentType.KICK, PunishmentType.KICK);

        types.forEach((theirs, ours) -> Assertions.assertEquals(ours, recordOf(FakePunishment.ban(1).type(theirs)).type()));
    }

    @Test
    void theDetailsAreCarriedOver() {
        Instant end = FakePunishment.START.plusSeconds(60);

        PunishmentRecord record = recordOf(FakePunishment.ban(5_000_000_000L).end(end));

        Assertions.assertEquals(5_000_000_000L, record.id());
        Assertions.assertEquals(NOTCH, record.player());
        Assertions.assertNull(record.name());
        Assertions.assertEquals(FakePunishment.REASON, record.reason());
        Assertions.assertEquals(FakePunishment.START, record.startedAt());
        Assertions.assertEquals(end, record.endsAt());
    }

    @Test
    void aPermanentPunishmentHasNoEnd() {
        Assertions.assertNull(recordOf(FakePunishment.ban(1).end(Punishment.PERMANENT_END_DATE)).endsAt());
    }

    @Test
    void theConsoleHasANameButNoUuid() {
        PunishmentRecord record = recordOf(FakePunishment.ban(1));

        Assertions.assertNull(record.staff());
        Assertions.assertEquals("Console", record.staffName());
    }

    @Test
    void aStaffMemberHasAUuidAndTheirNameIsLookedUpLater() {
        PunishmentRecord record = recordOf(FakePunishment.ban(1).operator(PlayerOperator.of(JEB)));

        Assertions.assertEquals(JEB, record.staff());
        Assertions.assertNull(record.staffName());
    }

    @Test
    void aRecordIsNeverLiftedBecauseTheSyncDecidesThat() {
        PunishmentRecord expired = recordOf(FakePunishment.ban(1).end(FakePunishment.START.plusSeconds(1)));

        Assertions.assertFalse(expired.lifted());
        Assertions.assertNull(expired.liftedAt());
        Assertions.assertNull(expired.liftedBy());
        Assertions.assertNull(expired.liftedByName());
    }
}
