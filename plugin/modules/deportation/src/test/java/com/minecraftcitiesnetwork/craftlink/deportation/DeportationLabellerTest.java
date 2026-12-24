package com.minecraftcitiesnetwork.craftlink.deportation;

import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentRecord;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentType;
import com.minecraftcitiesnetwork.deportation.api.Deportation;
import com.minecraftcitiesnetwork.deportation.api.DeportationApi;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class DeportationLabellerTest {

    private static final UUID NOTCH = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");
    private static final Instant STARTED = Instant.ofEpochSecond(1_798_761_600);
    private static final Instant MUTE_END = Instant.ofEpochSecond(1_801_353_600);
    private static final Instant RELEASE = Instant.ofEpochSecond(1_803_945_600);
    private static final String WORDING = "Deportation: Alt account (Expiry: 2027-01-30 12:00:00 UTC)";

    private final FakeDeportations deportations = new FakeDeportations();
    private final DeportationLabeller labeller = new DeportationLabeller(this.deportations,
            Clock.fixed(STARTED.plusSeconds(61), ZoneOffset.UTC));

    @Test
    void theLabelIsTheOneInTheContract() {
        Assertions.assertEquals("deportation", this.labeller.label());
    }

    @Test
    void itKnowsWhoIsDeported() {
        Assertions.assertFalse(this.labeller.hasOne(NOTCH));
        this.deportations.deport(NOTCH, "Alt account", null);
        Assertions.assertTrue(this.labeller.hasOne(NOTCH));
    }

    @Test
    void aPastDeportationKeepsItsOwnReasonAndEnd() {
        PunishmentRecord mute = mute(WORDING);

        Assertions.assertEquals(mute.asDeportation("Alt account", MUTE_END), this.labeller.label(mute, false));
    }

    @Test
    void aPastDeportationKeepsItsOwnWhenThePlayerIsDeportedAgainNow() {
        this.deportations.deport(NOTCH, "Second offence", RELEASE);
        PunishmentRecord mute = mute(WORDING);

        Assertions.assertEquals(mute.asDeportation("Alt account", MUTE_END), this.labeller.label(mute, false));
    }

    @Test
    void anActiveDeportationTakesReasonAndEndFromDeportation() {
        this.deportations.deport(NOTCH, "Second offence", RELEASE);
        PunishmentRecord mute = mute(WORDING);

        Assertions.assertEquals(mute.asDeportation("Second offence", RELEASE), this.labeller.label(mute, true));
    }

    @Test
    void anActiveDeportationThatIsPermanentHasNoEnd() {
        this.deportations.deport(NOTCH, "Second offence", null);
        PunishmentRecord mute = mute(WORDING);

        Assertions.assertEquals(mute.asDeportation("Second offence", null), this.labeller.label(mute, true));
    }

    @Test
    void anActiveDeportationKeepsItsOwnWhenDeportationHasNone() {
        PunishmentRecord mute = mute(WORDING);

        Assertions.assertEquals(mute.asDeportation("Alt account", MUTE_END), this.labeller.label(mute, true));
    }

    @Test
    void anActiveMuteWithOtherWordingThatEndsWithTheDeportationIsOne() {
        this.deportations.deport(NOTCH, "Alt account", MUTE_END.plusSeconds(1));
        PunishmentRecord mute = mute("Spam");

        Assertions.assertEquals(mute.asDeportation("Alt account", MUTE_END.plusSeconds(1)), this.labeller.label(mute, true));
    }

    @Test
    void anActiveMuteWithOtherWordingAndAnotherEndStaysAMute() {
        // Such as one given just after a release that this server hasn't heard of yet.
        PunishmentRecord mute = mute("Spam");
        this.deportations.deport(NOTCH, "Alt account", RELEASE);
        Assertions.assertEquals(mute, this.labeller.label(mute, true));
        this.deportations.deport(NOTCH, "Alt account", null);
        Assertions.assertEquals(mute, this.labeller.label(mute, true));
    }

    @Test
    void aMuteWithOtherWordingLessThanAMinuteOldStaysAMute() {
        // This server may not have heard yet that a permanent deportation was released just before it.
        this.deportations.deport(NOTCH, "Alt account", MUTE_END);
        DeportationLabeller early = new DeportationLabeller(this.deportations, Clock.fixed(STARTED.plusSeconds(59), ZoneOffset.UTC));

        Assertions.assertEquals(mute("Spam"), early.label(mute("Spam"), true));
        Assertions.assertEquals(PunishmentType.DEPORTATION, early.label(mute(WORDING), true).type());
    }

    @Test
    void aMuteWithOtherWordingThatIsNotActiveStaysAMute() {
        this.deportations.deport(NOTCH, "Alt account", MUTE_END);
        PunishmentRecord mute = mute("Spam");

        Assertions.assertEquals(mute, this.labeller.label(mute, false));
    }

    @Test
    void anActiveMuteOfAPlayerWhoIsNotDeportedStaysAMute() {
        PunishmentRecord mute = mute("Spam");

        Assertions.assertEquals(mute, this.labeller.label(mute, true));
    }

    @Test
    void anActiveMuteOnThePlayerAndTheirAddressStaysAMute() {
        this.deportations.deport(NOTCH, "Alt account", MUTE_END);
        PunishmentRecord mute = record(PunishmentType.MUTE, "Spam", false);

        Assertions.assertEquals(mute, this.labeller.label(mute, true));
    }

    @Test
    void aBanWithTheWordingStaysABan() {
        this.deportations.deport(NOTCH, "Alt account", RELEASE);
        PunishmentRecord ban = record(PunishmentType.BAN, WORDING, true);

        Assertions.assertEquals(ban, this.labeller.label(ban, true));
        Assertions.assertEquals(ban, this.labeller.label(ban, false));
    }

    private static @NotNull PunishmentRecord mute(@NotNull String reason) {
        return record(PunishmentType.MUTE, reason, true);
    }

    private static @NotNull PunishmentRecord record(@NotNull PunishmentType type, @NotNull String reason, boolean playerOnly) {
        return new PunishmentRecord(42, type, NOTCH, "Notch", reason, null, "Console", STARTED, MUTE_END, false,
                null, null, null, playerOnly);
    }

    /** Who is deported now. */
    private static final class FakeDeportations implements DeportationApi {

        private final Map<UUID, Deportation> current = new HashMap<>();

        void deport(@NotNull UUID player, @NotNull String reason, @Nullable Instant releaseAt) {
            this.current.put(player, new Deportation(player, "Notch", reason, releaseAt));
        }

        @Override
        public boolean isDeported(@NotNull UUID player) {
            return this.current.containsKey(player);
        }

        @Override
        public @NotNull Optional<Deportation> deportation(@NotNull UUID player) {
            return Optional.ofNullable(this.current.get(player));
        }
    }
}
