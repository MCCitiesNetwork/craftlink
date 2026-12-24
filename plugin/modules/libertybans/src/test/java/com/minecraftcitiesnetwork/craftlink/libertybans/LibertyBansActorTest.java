package com.minecraftcitiesnetwork.craftlink.libertybans;

import com.minecraftcitiesnetwork.craftlink.punishment.Edit;
import com.minecraftcitiesnetwork.craftlink.punishment.End;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentRecord;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentSource;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentType;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Supplier;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import space.arim.libertybans.api.AddressVictim;
import space.arim.libertybans.api.NetworkAddress;
import space.arim.omnibus.util.concurrent.CentralisedFuture;

class LibertyBansActorTest {

    private static final Instant END = FakePunishment.START.plusSeconds(7200);
    private static final Supplier<CentralisedFuture<Object>> SLOW = FakeLibertyBans.FUTURES::newIncompleteFuture;
    private static final Supplier<CentralisedFuture<Object>> FAILING =
            () -> FakeLibertyBans.FUTURES.failedFuture(new IllegalStateException("couldn't tell the other servers"));

    private final FakeLibertyBans libertyBans = new FakeLibertyBans();
    private final LibertyBansActor actor = new LibertyBansActor(this.libertyBans.api, Duration.ofMillis(200));

    private void active(@NotNull FakePunishment punishment) {
        this.libertyBans.history.add(punishment);
        this.libertyBans.active.add(punishment.id());
    }

    @Test
    void onlyOneInForceAndOfThatTypeIsActive() {
        active(FakePunishment.ban(1));
        this.libertyBans.history.add(FakePunishment.ban(2));
        active(FakePunishment.ban(3).victim(AddressVictim.of(NetworkAddress.of(new byte[] {(byte) 203, 0, 113, 7}))));

        Assertions.assertEquals(1, this.actor.active(1, PunishmentType.BAN).orElseThrow().id());
        Assertions.assertEquals(Optional.empty(), this.actor.active(1, PunishmentType.MUTE));
        Assertions.assertEquals(Optional.empty(), this.actor.active(2, PunishmentType.BAN));
        Assertions.assertEquals(Optional.empty(), this.actor.active(3, PunishmentType.BAN), "an address alone is nobody's");
    }

    @Test
    void aLiftIsEnforcedEverywhereAndAnnouncedNowhere() {
        active(FakePunishment.ban(1));

        Assertions.assertTrue(this.actor.lift(1, PunishmentType.BAN));

        Assertions.assertEquals(List.of("revoke BAN 1 GLOBAL NONE"), this.libertyBans.calls);
    }

    @Test
    void oneLiftedBeforeOnlyHasThisServersCopyCleared() {
        this.libertyBans.history.add(FakePunishment.ban(1).type(space.arim.libertybans.api.PunishmentType.MUTE));

        Assertions.assertFalse(this.actor.lift(1, PunishmentType.MUTE));

        Assertions.assertEquals(List.of("revoke MUTE 1 GLOBAL NONE", "unenforce 1 GLOBAL NONE"), this.libertyBans.calls);
    }

    @Test
    void aClearNoStandsWhenNothingCanBeReadAfterIt() {
        this.libertyBans.history.add(FakePunishment.ban(1));
        this.libertyBans.afterWrite = () -> this.libertyBans.trouble = FAILING;

        Assertions.assertFalse(this.actor.lift(1, PunishmentType.BAN));
    }

    @Test
    void oneThatStillStandsIsNotUnenforced() {
        // Active, but not of the type asked for.
        active(FakePunishment.ban(1));

        Assertions.assertFalse(this.actor.lift(1, PunishmentType.MUTE));

        Assertions.assertEquals(List.of("revoke MUTE 1 GLOBAL NONE"), this.libertyBans.calls);
    }

    @Test
    void aLiftThatWorkedButWhoseFollowUpFailedCountsAndIsFollowedUpOnce() {
        active(FakePunishment.ban(1));
        this.libertyBans.troubleAfter.put("revoke", FAILING);
        this.libertyBans.troubleAfter.put("unenforce", FAILING);

        Assertions.assertTrue(this.actor.lift(1, PunishmentType.BAN));

        Assertions.assertEquals(List.of("revoke BAN 1 GLOBAL NONE", "unenforce 1 GLOBAL NONE"), this.libertyBans.calls);
    }

    @Test
    void aLiftThatFailedOutrightIsUnavailable() {
        active(FakePunishment.ban(1));
        this.libertyBans.beforeWrite = () -> {
            throw new RejectedExecutionException("restarting");
        };

        Assertions.assertThrows(PunishmentSource.Unavailable.class, () -> this.actor.lift(1, PunishmentType.BAN));
        Assertions.assertEquals(1, this.libertyBans.calls.size());
    }

    @Test
    void onlyTheNamedPartsAreChanged() {
        active(FakePunishment.ban(1));

        PunishmentRecord reworded = this.actor.change(1, new Edit("New", null)).orElseThrow();
        PunishmentRecord shorter = this.actor.change(1, new Edit(null, new End(END))).orElseThrow();
        PunishmentRecord both = this.actor.change(1, new Edit("Newer", new End(null))).orElseThrow();

        Assertions.assertEquals("New", reworded.reason());
        Assertions.assertNull(reworded.endsAt());
        Assertions.assertEquals("New", shorter.reason());
        Assertions.assertEquals(END, shorter.endsAt());
        Assertions.assertEquals("Newer", both.reason());
        Assertions.assertNull(both.endsAt());
        Assertions.assertEquals(List.of("modify [setReason] 1", "modify [setEndDate] 1", "modify [setReason, setEndDate] 1"),
                this.libertyBans.calls);
    }

    @Test
    void oneNoLongerInForceIsNotChanged() {
        // LibertyBans would change it, and enforce it again.
        this.libertyBans.history.add(FakePunishment.ban(1));

        Assertions.assertEquals(Optional.empty(), this.actor.change(1, new Edit("New", null)));
        Assertions.assertEquals(List.of(), this.libertyBans.calls);
    }

    @Test
    void aChangeThatWasSavedButNotEnforcedIsEnforcedOnce() {
        active(FakePunishment.ban(1));
        this.libertyBans.troubleAfter.put("modify", FAILING);
        this.libertyBans.troubleAfter.put("enforce", FAILING);

        Assertions.assertEquals("New", this.actor.change(1, new Edit("New", new End(END))).orElseThrow().reason());

        Assertions.assertEquals(List.of("modify [setReason, setEndDate] 1", "enforce 1 GLOBAL NONE"), this.libertyBans.calls);
    }

    @Test
    void aChangeThatWasNotSavedIsUnavailable() {
        active(FakePunishment.ban(1));
        this.libertyBans.beforeWrite = () -> {
            throw new RejectedExecutionException("restarting");
        };

        Assertions.assertThrows(PunishmentSource.Unavailable.class, () -> this.actor.change(1, new Edit("New", null)));
    }

    @Test
    void aSlowAnswerIsUnavailableAfterTheLimit() {
        active(FakePunishment.ban(1));
        this.libertyBans.troubleAfter.put("revoke", SLOW);
        this.libertyBans.troubleAfter.put("modify", SLOW);

        Assertions.assertTimeout(Duration.ofSeconds(2), () -> {
            Assertions.assertThrows(PunishmentSource.Unavailable.class, () -> this.actor.change(1, new Edit("New", null)));
            Assertions.assertThrows(PunishmentSource.Unavailable.class, () -> this.actor.lift(1, PunishmentType.BAN));
        });
    }

    @Test
    void aSlowReadIsUnavailableToo() {
        this.libertyBans.trouble = SLOW;

        Assertions.assertThrows(PunishmentSource.Unavailable.class, () -> this.actor.active(1, PunishmentType.BAN));
        Assertions.assertThrows(PunishmentSource.Unavailable.class, () -> this.actor.change(1, new Edit("New", null)));
        Assertions.assertEquals(List.of(), this.libertyBans.calls);
    }

    @Test
    void anInterruptedWaitMeansThatCraftLinkIsStopping() {
        active(FakePunishment.ban(1));
        this.libertyBans.troubleAfter.put("revoke", SLOW);
        Thread.currentThread().interrupt();

        Assertions.assertThrows(CancellationException.class, () -> this.actor.lift(1, PunishmentType.BAN));
        Assertions.assertTrue(Thread.interrupted(), "the flag is kept, and cleared here for the next test");
    }
}
