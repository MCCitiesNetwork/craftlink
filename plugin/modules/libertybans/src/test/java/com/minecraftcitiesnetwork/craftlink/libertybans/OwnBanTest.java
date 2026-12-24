package com.minecraftcitiesnetwork.craftlink.libertybans;

import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentSource;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import space.arim.libertybans.api.AddressVictim;
import space.arim.libertybans.api.CompositeVictim;
import space.arim.libertybans.api.NetworkAddress;
import space.arim.libertybans.api.PlayerVictim;
import space.arim.libertybans.api.PunishmentType;

class OwnBanTest {

    private static final UUID NOTCH = FakePunishment.NOTCH;
    private static final UUID SIBLING = new UUID(1, 2);
    private static final NetworkAddress ADDRESS = NetworkAddress.of(new byte[] {(byte) 203, 0, 113, 7});

    private final FakeLibertyBans libertyBans = new FakeLibertyBans();
    private final OwnBan ownBan = new OwnBan(this.libertyBans.api, Duration.ofMillis(200));

    /** LibertyBans finds these for the login, by the player or by the address. */
    private boolean test(@NotNull FakePunishment... applicable) {
        this.libertyBans.history.clear();
        this.libertyBans.active.clear();
        this.libertyBans.history.addAll(List.of(applicable));
        for (FakePunishment punishment : applicable) {
            this.libertyBans.active.add(punishment.id());
        }
        return this.ownBan.test(NOTCH, ADDRESS.toInetAddress());
    }

    @Test
    void aBanOnThePlayerIsTheirOwn() {
        Assertions.assertTrue(test(FakePunishment.ban(1)));
        Assertions.assertTrue(test(FakePunishment.ban(1).victim(CompositeVictim.of(NOTCH, ADDRESS))));
    }

    @Test
    void aBanOnTheAddressAloneIsNot() {
        Assertions.assertFalse(test(FakePunishment.ban(1).victim(AddressVictim.of(ADDRESS))));
        Assertions.assertFalse(test(FakePunishment.ban(1).victim(CompositeVictim.of(CompositeVictim.WILDCARD_UUID, ADDRESS))));
    }

    @Test
    void aSiblingsBanIsNot() {
        Assertions.assertFalse(test(FakePunishment.ban(1).victim(CompositeVictim.of(SIBLING, ADDRESS))));
        Assertions.assertFalse(test(FakePunishment.ban(1).victim(PlayerVictim.of(SIBLING))));
    }

    @Test
    void theirOwnIsFoundBehindOthers() {
        FakePunishment longer = FakePunishment.ban(1).victim(AddressVictim.of(ADDRESS));
        FakePunishment own = FakePunishment.ban(2).end(FakePunishment.START.plusSeconds(60));

        Assertions.assertTrue(test(longer, own));
        Assertions.assertTrue(test(own, longer));
    }

    @Test
    void onlyActiveBansThatApplyOnThisServerAreAskedFor() {
        Assertions.assertFalse(test(FakePunishment.ban(1).type(PunishmentType.MUTE)));
        test(FakePunishment.ban(1));
        this.libertyBans.active.clear();
        Assertions.assertFalse(this.ownBan.test(NOTCH, ADDRESS.toInetAddress()), "a past ban");

        Assertions.assertEquals(NOTCH, this.libertyBans.askedFor.uuid());
        Assertions.assertEquals(ADDRESS, this.libertyBans.askedFor.address());
        Assertions.assertEquals(Set.of(this.libertyBans.global, this.libertyBans.here), this.libertyBans.askedFor.scopes());
    }

    @Test
    void noAnswerThrowsForTheCallerToDealWith() {
        this.libertyBans.trouble = FakeLibertyBans.FUTURES::newIncompleteFuture;

        Assertions.assertThrows(PunishmentSource.Unavailable.class, () -> test(FakePunishment.ban(1)));
    }
}
