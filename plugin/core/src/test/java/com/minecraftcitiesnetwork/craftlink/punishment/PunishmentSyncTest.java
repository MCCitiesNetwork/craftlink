package com.minecraftcitiesnetwork.craftlink.punishment;

import com.minecraftcitiesnetwork.craftlink.FakeForumApi;
import com.minecraftcitiesnetwork.craftlink.MutableClock;
import com.minecraftcitiesnetwork.craftlink.RecordingLog;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.PunishmentBatch;
import com.minecraftcitiesnetwork.craftlink.forum.PunishmentLease;
import com.minecraftcitiesnetwork.craftlink.forum.PunishmentReply;
import com.minecraftcitiesnetwork.craftlink.forum.PunishmentResult;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PunishmentSyncTest {

    private static final Instant NOW = FakePunishmentSource.NOW;
    private static final UUID INSTANCE = UUID.randomUUID();
    private static final UUID PLAYER = UUID.randomUUID();
    private static final UUID STAFF = UUID.randomUUID();

    private final FakeForumApi forum = new FakeForumApi();
    private final FakePunishmentSource source = new FakePunishmentSource();
    private final FakeLabeller labeller = new FakeLabeller();
    private final PunishmentRegistry registry = new PunishmentRegistry();
    private final MutableClock clock = new MutableClock(NOW);
    private final RecordingLog log = new RecordingLog();
    private final PunishmentSync sync = new PunishmentSync(this.forum, this.registry, INSTANCE, this.clock, this.log.logger);
    // Severe records a test expects. Any other means the sync stopped on a bug, so "nothing was sent" would prove nothing.
    private int severeExpected;

    @BeforeEach
    void start() {
        this.forum.clock = this.clock;
        this.registry.source(this.source);
    }

    @AfterEach
    void nothingWentWrongUnexpectedly() {
        Assertions.assertEquals(this.severeExpected, this.log.count(Level.SEVERE), () -> String.valueOf(this.log.messages()));
    }

    // Reading history

    @Test
    void aFirstSyncSendsAllHistoryOldestFirstAndEndsTheRead() {
        this.source.addActive(bans(1, 120));

        Assertions.assertTrue(cycle());
        Assertions.assertTrue(cycle());
        Assertions.assertFalse(cycle());

        Assertions.assertEquals(List.of(50, 50, 20), this.forum.punishmentBatches.stream().map(b -> b.punishments().size()).toList());
        Assertions.assertEquals(LongStream.rangeClosed(1, 120).boxed().toList(), sentIds());
        Assertions.assertEquals(List.of(false, false, true), this.forum.punishmentBatches.stream().map(PunishmentBatch::historyEnd).toList());
    }

    @Test
    void punishmentsInTheSameSecondAreAllSent() {
        this.source.addActive(LongStream.rangeClosed(1, 120).mapToObj(id -> FakePunishmentSource.banAt(id, NOW)).toList());

        cycle();
        cycle();
        cycle();

        Assertions.assertEquals(LongStream.rangeClosed(1, 120).boxed().toList(), sentIds());
    }

    @Test
    void aPageWithNothingToSendStillMovesTheCursor() {
        this.source.addHidden(bans(1, 50));
        this.source.addActive(bans(51, 51));

        cycle();
        cycle();

        Assertions.assertEquals(50, this.forum.punishmentBatches.getFirst().cursor().id());
        Assertions.assertEquals(List.of(51L), sentIds());
    }

    @Test
    void aFullLastPageEndsTheReadInTheNextCycle() {
        this.source.addActive(bans(1, 50));

        Assertions.assertTrue(cycle());
        Assertions.assertFalse(cycle());

        Assertions.assertEquals(new PunishmentBatch(List.of(), List.of(), null, true), this.forum.punishmentBatches.getLast());
        Assertions.assertEquals(2, this.forum.punishmentBatches.size());
    }

    @Test
    void aCursorTheForumResetIsFollowedInTheNextCycle() {
        this.source.addActive(bans(1, 3));
        cycle();
        cycle();
        this.forum.punishmentBatches.clear();

        this.forum.lease = () -> new PunishmentLease.Granted(null, true);
        this.sync.run(() -> false);

        Assertions.assertEquals(List.of(1L, 2L, 3L), sentIds());
    }

    @Test
    void caughtUpWithNoFullReadNothingIsSent() {
        this.source.addActive(bans(1, 3));
        cycle();
        this.forum.punishmentBatches.clear();

        Assertions.assertFalse(cycle());

        Assertions.assertEquals(List.of(), this.forum.punishmentBatches);
        Assertions.assertEquals(new PunishmentSyncStatus(PunishmentSyncStatus.State.SYNCING, NOW, false), this.sync.status());
    }

    // What counts as lifted

    @Test
    void aPunishmentNoLongerActiveIsLiftedUnlessItIsAKickOrHasEnded() {
        this.source.addActive(List.of(FakePunishmentSource.ban(1)));
        this.source.addHistory(List.of(FakePunishmentSource.ban(2),
                record(3, PunishmentType.KICK, "Spam", NOW.minusSeconds(500), null),
                record(4, PunishmentType.BAN, "Spam", NOW.minusSeconds(400), NOW.minusSeconds(100))));

        cycle();

        Assertions.assertEquals(Map.of(1L, false, 2L, true, 3L, false, 4L, false), sentLifted());
    }

    @Test
    void aPunishmentThatStartedAboutWhenTheListWasReadIsNotLifted() {
        this.source.addHistory(List.of(FakePunishmentSource.banAt(1, NOW.minusSeconds(60)),
                FakePunishmentSource.banAt(2, NOW.minusSeconds(59)), FakePunishmentSource.banAt(3, NOW.plusSeconds(5))));

        cycle();

        Assertions.assertEquals(Map.of(1L, true, 2L, false, 3L, false), sentLifted());
    }

    @Test
    void aPunishmentAboutToEndIsNotLifted() {
        this.source.addHistory(List.of(record(1, PunishmentType.BAN, "Spam", NOW.minusSeconds(500), NOW.plusSeconds(59)),
                record(2, PunishmentType.BAN, "Spam", NOW.minusSeconds(400), NOW.plusSeconds(60))));

        cycle();

        Assertions.assertEquals(Map.of(1L, false, 2L, true), sentLifted());
    }

    @Test
    void aBanAndItsPardonBeforeOneCycleAreOnlyEverSentAsLifted() {
        cycle();
        // Given and lifted within the minute in which a missing punishment still counts as active.
        PunishmentRecord ban = FakePunishmentSource.banAt(1, NOW.minusSeconds(5));
        this.registry.changed(ban);
        this.registry.changed(ban.asLifted(NOW, null, "Console"));
        this.source.addHistory(List.of(ban));
        this.clock.advance(Duration.ofSeconds(10));

        cycle();
        // Read again from the start, first with the old active list, then with a new one.
        this.forum.lease = () -> new PunishmentLease.Granted(null, true);
        this.sync.run(() -> false);
        this.clock.advance(Duration.ofMinutes(2));
        this.sync.run(() -> false);

        Assertions.assertTrue(sentIds().size() >= 3, "sent from the event and from history");
        Assertions.assertTrue(sent().stream().allMatch(PunishmentRecord::lifted), () -> String.valueOf(sent()));
    }

    @Test
    void aBanAndItsPardonJustBeforeTheListIsReadAreOnlyEverSentAsLifted() {
        PunishmentRecord ban = FakePunishmentSource.banAt(1, NOW.minusSeconds(5));
        this.source.addHistory(List.of(ban));
        this.registry.changed(ban.asLifted(NOW, null, "Console"));

        // Sends the event, reads the active list, then sends the ban again from history.
        cycle();

        Assertions.assertEquals(List.of(1L, 1L), sentIds());
        Assertions.assertTrue(sent().stream().allMatch(PunishmentRecord::lifted), () -> String.valueOf(sent()));
    }

    @Test
    void aPardonThatWaitsIsNotReplacedByAnOlderReport() {
        this.forum.lease = PunishmentLease.Refused::new;
        this.registry.changed(FakePunishmentSource.ban(1).asLifted(NOW, STAFF, null));
        this.sync.run(() -> false);
        this.registry.changed(FakePunishmentSource.ban(1));
        this.source.names.put(STAFF, "Steve");

        this.sync.run(() -> false);

        Assertions.assertEquals("Steve", sent().getFirst().liftedByName());
    }

    @Test
    void aBanOnTheListReadBeforeItsPardonIsSentFromHistoryAsLifted() {
        this.source.addActive(bans(1, 1));
        cycle();
        this.source.activeIds.clear();
        this.registry.changed(FakePunishmentSource.ban(1).asLifted(NOW, null, "Console"));
        this.forum.punishmentBatches.clear();
        this.clock.advance(Duration.ofSeconds(10));

        this.forum.lease = () -> new PunishmentLease.Granted(null, true);
        this.sync.run(() -> false);
        this.sync.run(() -> false);

        Assertions.assertTrue(sent().stream().allMatch(PunishmentRecord::lifted), () -> String.valueOf(sent()));
    }

    // Events

    @Test
    void anEventFromAServerWithoutTheLeaseCarriesNothingElse() {
        this.forum.lease = PunishmentLease.Refused::new;
        this.registry.changed(FakePunishmentSource.ban(1));

        Assertions.assertFalse(this.sync.run(() -> false));

        Assertions.assertEquals(List.of(new PunishmentBatch(List.of(FakePunishmentSource.ban(1)), List.of(), null, false)),
                this.forum.punishmentBatches);
        Assertions.assertEquals(PunishmentSyncStatus.State.OTHER_SERVER, this.sync.status().state());
    }

    @Test
    void aPardonIsSentWithTheNameOfWhoLiftedItWithAndWithoutTheLease() {
        this.source.names.put(STAFF, "Steve");
        this.registry.changed(FakePunishmentSource.ban(1).asLifted(NOW, STAFF, null));
        cycle();
        this.forum.lease = PunishmentLease.Refused::new;
        this.registry.changed(FakePunishmentSource.ban(2).asLifted(NOW, STAFF, null));
        this.sync.run(() -> false);

        Assertions.assertEquals(List.of(1L, 2L), sentIds());
        Assertions.assertEquals(List.of("Steve", "Steve"), sent().stream().map(PunishmentRecord::liftedByName).toList());
    }

    @Test
    void aPardonWaitsForTheNameUpToThreeTries() {
        this.forum.lease = PunishmentLease.Refused::new;
        this.registry.changed(FakePunishmentSource.ban(1).asLifted(NOW, STAFF, null));

        Assertions.assertTrue(this.sync.run(() -> false));
        Assertions.assertTrue(this.sync.run(() -> false));
        Assertions.assertEquals(List.of(), this.forum.punishmentBatches);
        Assertions.assertFalse(this.sync.run(() -> false));

        Assertions.assertEquals(List.of(1L), sentIds());
        Assertions.assertEquals(STAFF, sent().getFirst().liftedBy());
        Assertions.assertNull(sent().getFirst().liftedByName());
    }

    @Test
    void aPardonFoundOnTheSecondTryIsSentWithItsName() {
        this.forum.lease = PunishmentLease.Refused::new;
        this.registry.changed(FakePunishmentSource.ban(1).asLifted(NOW, STAFF, null));
        this.sync.run(() -> false);
        this.source.names.put(STAFF, "Steve");

        this.sync.run(() -> false);

        Assertions.assertEquals("Steve", sent().getFirst().liftedByName());
    }

    @Test
    void aPardonWaitingForItsNameIsNotLostWhenHistoryHasThePunishmentToo() {
        this.source.addHistory(bans(1, 1));
        this.registry.changed(FakePunishmentSource.ban(1).asLifted(NOW, STAFF, null));

        cycle();
        this.source.names.put(STAFF, "Steve");
        cycle();

        Assertions.assertEquals("Steve", sent().getLast().liftedByName());
    }

    @Test
    void aDeportationIsSentFromTheMuteOnTheActiveList() {
        this.registry.labeller(this.labeller);
        this.forum.lease = PunishmentLease.Refused::new;
        this.source.addHistory(List.of(deportationMute(1, NOW.minusSeconds(300))));
        this.source.addActive(List.of(deportationMute(2, NOW.minusSeconds(100))));
        this.registry.deported(PLAYER);

        this.sync.run(() -> false);

        Assertions.assertEquals(List.of(deportationMute(2, NOW.minusSeconds(100)).asDeportation("Alt", null)), sent());
    }

    @Test
    void aDeportationKnownOnlyByItsPlayerIsRecognisedWhileActive() {
        this.registry.labeller(this.labeller);
        this.labeller.deportedNow.add(PLAYER);
        this.forum.lease = PunishmentLease.Refused::new;
        this.source.addActive(List.of(record(1, PunishmentType.MUTE, "Reworded", NOW.minusSeconds(100), null)));
        this.registry.deported(PLAYER);

        this.sync.run(() -> false);

        Assertions.assertEquals(List.of(PunishmentType.DEPORTATION), sent().stream().map(PunishmentRecord::type).toList());
    }

    @Test
    void aDeportationKeepsItsLabelWhenItIsSentAgainLater() {
        this.registry.labeller(this.labeller);
        this.labeller.deportedNow.add(PLAYER);
        this.forum.lease = PunishmentLease.Refused::new;
        this.source.addActive(List.of(record(1, PunishmentType.MUTE, "Reworded", NOW.minusSeconds(100), null)));
        this.registry.deported(PLAYER);
        this.forum.punishmentResults = record -> new PunishmentResult.StoreFailed();
        this.sync.run(() -> false);

        this.sync.run(() -> false);

        Assertions.assertEquals(List.of(PunishmentType.DEPORTATION, PunishmentType.DEPORTATION), sent().stream().map(PunishmentRecord::type).toList());
    }

    @Test
    void aDeportedPlayerWhoseOnlySuchMuteHasEndedSendsNothing() {
        this.registry.labeller(this.labeller);
        this.forum.lease = PunishmentLease.Refused::new;
        this.source.addHistory(List.of(deportationMute(1, NOW.minusSeconds(300))));
        this.source.addActive(List.of(record(2, PunishmentType.MUTE, "Spam", NOW.minusSeconds(200), null)));
        this.registry.deported(PLAYER);

        this.sync.run(() -> false);

        Assertions.assertEquals(List.of(), this.forum.punishmentBatches);
    }

    @Test
    void anActiveListFromAnEarlierCycleDoesNotMakeAMuteADeportation() {
        this.registry.labeller(this.labeller);
        this.source.addActive(List.of(record(1, PunishmentType.MUTE, "Spam", NOW.minusSeconds(300), null)));
        cycle();
        this.forum.punishmentBatches.clear();
        this.labeller.deportedNow.add(PLAYER);
        this.clock.advance(Duration.ofSeconds(10));

        this.forum.lease = () -> new PunishmentLease.Granted(null, false);
        this.sync.run(() -> false);

        Assertions.assertEquals(List.of(PunishmentType.MUTE), sent().stream().map(PunishmentRecord::type).toList());
    }

    @Test
    void aReleaseLiftsTheNewestDeportationThatHadStarted() {
        this.registry.labeller(this.labeller);
        this.source.names.put(STAFF, "Steve");
        this.forum.lease = PunishmentLease.Refused::new;
        this.source.addHistory(List.of(deportationMute(1, NOW.minusSeconds(300)), deportationMute(2, NOW.minusSeconds(100)),
                record(3, PunishmentType.MUTE, "Spam", NOW.minusSeconds(50), null)));
        this.registry.released(PLAYER, STAFF, NOW.minusSeconds(100));

        this.sync.run(() -> false);

        Assertions.assertEquals(List.of(deportationMute(2, NOW.minusSeconds(100)).asDeportation("Alt", null)
                .asLifted(NOW.minusSeconds(100), STAFF, "Steve")), sent());
    }

    @Test
    void aReleaseAndANewDeportationBeforeOneCycleLiftOnlyTheFirst() {
        this.registry.labeller(this.labeller);
        this.source.names.put(STAFF, "Steve");
        this.forum.lease = PunishmentLease.Refused::new;
        this.source.addHistory(List.of(deportationMute(1, NOW.minusSeconds(300))));
        this.source.addActive(List.of(deportationMute(2, NOW.minusSeconds(5))));
        this.registry.released(PLAYER, STAFF, NOW.minusSeconds(10));
        this.registry.deported(PLAYER);

        this.sync.run(() -> false);

        Assertions.assertEquals(Map.of(1L, true, 2L, false), sentLifted());
    }

    @Test
    void anOrdinaryMuteFollowedByADeportationGivesOneOfEach() {
        this.registry.labeller(this.labeller);
        this.labeller.deportedNow.add(PLAYER);
        this.forum.lease = PunishmentLease.Refused::new;
        PunishmentRecord mute = record(1, PunishmentType.MUTE, "Spam", NOW.minusSeconds(20), null);
        this.source.addHistory(List.of(mute));
        this.source.addActive(List.of(record(2, PunishmentType.MUTE, "Reworded", NOW.minusSeconds(10), null)));
        this.registry.changed(mute);
        this.registry.deported(PLAYER);

        this.sync.run(() -> false);

        Assertions.assertEquals(Map.of(1L, PunishmentType.MUTE, 2L, PunishmentType.DEPORTATION),
                sent().stream().collect(Collectors.toMap(PunishmentRecord::id, PunishmentRecord::type)));
    }

    // Labels and names

    @Test
    void theLabelGoesWithTheLeaseAndRecordsAreLabelled() {
        this.source.addActive(List.of(deportationMute(1, NOW.minusSeconds(100))));
        cycle();
        this.registry.labeller(this.labeller);
        this.forum.lease = () -> new PunishmentLease.Granted(null, true);
        this.sync.run(() -> false);

        Assertions.assertEquals(List.of(Set.of(), Set.of("deportation")), this.forum.leaseLabels);
        Assertions.assertEquals(List.of(PunishmentType.MUTE, PunishmentType.DEPORTATION),
                sent().stream().map(PunishmentRecord::type).toList());
    }

    @Test
    void namesAreAskedForOnlyForTheRecordsBeingSent() {
        this.forum.lease = PunishmentLease.Refused::new;
        bans(1, 60).forEach(this.registry::changed);
        this.source.names.put(new UUID(0, 1), "Alex");

        Assertions.assertTrue(this.sync.run(() -> false));

        Assertions.assertEquals(List.of(LongStream.rangeClosed(1, 50).mapToObj(id -> new UUID(0, id)).collect(Collectors.toSet())),
                this.source.namesAsked);
        Assertions.assertEquals("Alex", sent().getFirst().name());

        Assertions.assertFalse(this.sync.run(() -> false));
        Assertions.assertEquals(60, sentIds().size());
        this.sync.run(() -> false);
        Assertions.assertEquals(2, this.source.namesAsked.size(), "nothing is sent, so no names are needed");
    }

    // Results

    @Test
    void aPunishmentTheForumCannotStoreIsTriedThreeTimesWithOneWarning() {
        this.source.addActive(bans(1, 1));
        this.forum.punishmentResults = record -> new PunishmentResult.StoreFailed();

        Assertions.assertTrue(cycle());
        Assertions.assertTrue(cycle());
        cycle();
        this.forum.punishmentResults = record -> new PunishmentResult.Stored();

        Assertions.assertEquals(List.of(1L, 1L, 1L), sentIds());
        Assertions.assertEquals(1, this.log.count(Level.WARNING));
        Assertions.assertTrue(this.log.last().contains("1"), this.log.last());
    }

    @Test
    void aRefusedPunishmentIsDroppedAtOnceWithItsIdAndCode() {
        this.forum.lease = PunishmentLease.Refused::new;
        this.registry.changed(FakePunishmentSource.ban(77));
        this.registry.changed(FakePunishmentSource.ban(78));
        this.forum.punishmentResults = record -> record.id() == 77 ? new PunishmentResult.Refused("craftlink_invalid_punishment")
                : new PunishmentResult.Stored();

        Assertions.assertFalse(this.sync.run(() -> false));
        this.sync.run(() -> false);

        Assertions.assertEquals(List.of(77L, 78L), sentIds());
        Assertions.assertEquals(1, this.log.count(Level.WARNING));
        Assertions.assertTrue(this.log.last().contains("77") && this.log.last().contains("craftlink_invalid_punishment"), this.log.last());
    }

    @Test
    void theReadDoesNotEndWhileAPunishmentWaitsToBeStored() {
        this.source.addActive(bans(1, 1));
        this.forum.punishmentResults = record -> new PunishmentResult.StoreFailed();
        cycle();
        this.forum.punishmentBatches.clear();

        cycle();
        Assertions.assertEquals(List.of(new PunishmentBatch(List.of(FakePunishmentSource.ban(1)), List.of(), null, false)),
                this.forum.punishmentBatches);

        this.forum.punishmentResults = record -> new PunishmentResult.Stored();
        cycle();
        Assertions.assertEquals(new PunishmentBatch(List.of(), List.of(), null, true), this.forum.punishmentBatches.getLast());
        Assertions.assertEquals(3, this.forum.punishmentBatches.size());
    }

    // Failures

    @Test
    void losingTheLeasePartWayDoesNotFailTheCycle() {
        this.source.addActive(bans(1, 1));
        this.forum.punishmentReply = PunishmentReply.LeaseNotHeld::new;

        Assertions.assertDoesNotThrow(() -> this.sync.run(() -> false));
        Assertions.assertEquals(PunishmentSyncStatus.State.OTHER_SERVER, this.sync.status().state());
    }

    @Test
    void anEventIsKeptWhenTheLeaseIsLostPartWay() {
        this.registry.changed(FakePunishmentSource.ban(1));
        this.forum.punishmentReply = PunishmentReply.LeaseNotHeld::new;
        Assertions.assertTrue(this.sync.run(() -> false));
        Assertions.assertEquals(1, this.forum.punishmentBatches.size(), "nothing more is sent in that cycle");

        this.forum.punishmentReply = null;
        this.forum.lease = PunishmentLease.Refused::new;
        this.sync.run(() -> false);

        Assertions.assertEquals(List.of(1L, 1L), sentIds());
    }

    @Test
    void aModuleErrorStopsTheSourceAndIsLoggedOnce() {
        this.severeExpected = 1;
        this.source.failure = new IllegalStateException("bug");
        this.sync.run(() -> false);
        this.sync.run(() -> false);
        this.sync.forget();

        Assertions.assertEquals(1, this.log.count(Level.SEVERE));
        Assertions.assertEquals(PunishmentSyncStatus.State.STOPPED, this.sync.status().state());
        Assertions.assertEquals(1, this.forum.leaseLabels.size());
    }

    @Test
    void aModuleClassThatNoLongerLoadsStopsTheSourceToo() {
        this.severeExpected = 1;
        this.registry.labeller(new PunishmentLabeller() {
            @Override
            public @NotNull String label() {
                throw new NoClassDefFoundError("gone after a jar swap");
            }

            @Override
            public @NotNull PunishmentRecord label(@NotNull PunishmentRecord record, boolean active) {
                return record;
            }
        });

        Assertions.assertFalse(this.sync.run(() -> false));
        Assertions.assertEquals(PunishmentSyncStatus.State.STOPPED, this.sync.status().state());
    }

    @Test
    void anOutageIsThrownAndKeepsTheEventsTakenBeforeIt() {
        this.registry.labeller(this.labeller);
        this.source.names.put(STAFF, "Steve");
        this.forum.lease = PunishmentLease.Refused::new;
        this.source.addHistory(List.of(deportationMute(2, NOW.minusSeconds(300))));
        this.registry.changed(FakePunishmentSource.ban(1));
        this.registry.released(PLAYER, STAFF, NOW);
        this.source.failure = unavailable();

        Assertions.assertThrows(PunishmentSource.Unavailable.class, () -> this.sync.run(() -> false));
        this.source.failure = null;
        this.sync.run(() -> false);

        Assertions.assertEquals(Set.of(1L, 2L), Set.copyOf(sentIds()));
    }

    @Test
    void aForumFailureIsThrownAndKeepsTheEventsTakenBeforeIt() {
        this.registry.changed(FakePunishmentSource.ban(1));
        this.forum.punishmentReply = FakeForumApi.failing(ForumException.Kind.UNREACHABLE);
        Assertions.assertThrows(ForumException.class, () -> this.sync.run(() -> false));
        this.forum.punishmentReply = null;
        this.forum.lease = FakeForumApi.failing(ForumException.Kind.UNREACHABLE);
        Assertions.assertThrows(ForumException.class, () -> this.sync.run(() -> false));

        this.forum.lease = PunishmentLease.Refused::new;
        this.sync.run(() -> false);

        Assertions.assertEquals(List.of(1L, 1L), sentIds());
    }

    @Test
    void whileTheSourceIsDownNoLeaseIsAskedFor() {
        this.source.failure = unavailable();
        Assertions.assertThrows(PunishmentSource.Unavailable.class, () -> this.sync.run(() -> false));
        Assertions.assertThrows(PunishmentSource.Unavailable.class, () -> this.sync.run(() -> false));
        Assertions.assertThrows(PunishmentSource.Unavailable.class, () -> this.sync.run(() -> false));
        Assertions.assertEquals(1, this.forum.leaseLabels.size());

        this.source.failure = null;
        this.sync.run(() -> false);

        Assertions.assertEquals(2, this.forum.leaseLabels.size());
        Assertions.assertEquals(PunishmentSyncStatus.State.SYNCING, this.sync.status().state());
    }

    @Test
    void anOlderForumIsSentNothingAndLoggedOnce() {
        this.forum.lease = PunishmentLease.Unsupported::new;
        this.registry.changed(FakePunishmentSource.ban(1));

        Assertions.assertFalse(this.sync.run(() -> false));
        Assertions.assertFalse(this.sync.run(() -> false));

        Assertions.assertEquals(List.of(), this.forum.punishmentBatches);
        Assertions.assertEquals(1, this.log.count(Level.INFO));
        Assertions.assertEquals(PunishmentSyncStatus.State.UNSUPPORTED, this.sync.status().state());

        this.forum.lease = PunishmentLease.Refused::new;
        this.sync.run(() -> false);
        Assertions.assertEquals(List.of(), this.forum.punishmentBatches, "what waited for an older forum is dropped");
    }

    @Test
    void stoppingBeforeTheFirstRequestSendsNothing() {
        this.registry.changed(FakePunishmentSource.ban(1));

        Assertions.assertFalse(this.sync.run(() -> true));

        Assertions.assertEquals(List.of(), this.forum.leaseLabels);
        Assertions.assertEquals(List.of(), this.forum.punishmentBatches);
    }

    @Test
    void stoppingAfterTheLeaseSendsNothingMore() {
        this.source.addActive(bans(1, 1));

        this.sync.run(() -> !this.forum.leaseLabels.isEmpty());

        Assertions.assertEquals(1, this.forum.leaseLabels.size());
        Assertions.assertEquals(List.of(), this.forum.punishmentBatches);
    }

    @Test
    void withoutASourceNothingIsSent() {
        this.registry.source(null);
        this.registry.changed(FakePunishmentSource.ban(1));

        Assertions.assertFalse(this.sync.run(() -> false));

        Assertions.assertEquals(List.of(), this.forum.leaseLabels);
        Assertions.assertEquals(PunishmentSyncStatus.State.NO_SOURCE, this.sync.status().state());

        this.registry.source(this.source);
        Assertions.assertEquals(PunishmentSyncStatus.State.WAITING, this.sync.status().state());
        this.forum.lease = PunishmentLease.Refused::new;
        this.sync.run(() -> false);
        Assertions.assertEquals(List.of(), this.forum.punishmentBatches, "events without a source are discarded");
    }

    @Test
    void newSettingsForgetWhatTheForumSaid() {
        cycle();

        this.sync.forget();

        Assertions.assertEquals(new PunishmentSyncStatus(PunishmentSyncStatus.State.WAITING, null, false), this.sync.status());
    }

    /** Runs a cycle with the lease the forum would give. */
    private boolean cycle() {
        this.forum.lease = this.forum::leaseFromBatches;
        return this.sync.run(() -> false);
    }

    private @NotNull List<PunishmentRecord> sent() {
        return this.forum.punishmentBatches.stream().flatMap(batch -> batch.punishments().stream()).toList();
    }

    private @NotNull List<Long> sentIds() {
        return sent().stream().map(PunishmentRecord::id).toList();
    }

    /** Whether each punishment was last sent as lifted. */
    private @NotNull Map<Long, Boolean> sentLifted() {
        return sent().stream().collect(Collectors.toMap(PunishmentRecord::id, PunishmentRecord::lifted, (first, last) -> last));
    }

    private static @NotNull List<PunishmentRecord> bans(long first, long last) {
        return LongStream.rangeClosed(first, last).mapToObj(FakePunishmentSource::ban).toList();
    }

    private static @NotNull PunishmentRecord record(long id, @NotNull PunishmentType type, @NotNull String reason,
                                                    @NotNull Instant startedAt, @Nullable Instant endsAt) {
        return FakePunishmentSource.record(id, type, PLAYER, reason, startedAt, endsAt);
    }

    private static @NotNull PunishmentRecord deportationMute(long id, @NotNull Instant startedAt) {
        return record(id, PunishmentType.MUTE, FakeLabeller.PREFIX + "Alt", startedAt, null);
    }

    private static @NotNull PunishmentSource.Unavailable unavailable() {
        return new PunishmentSource.Unavailable("LibertyBans took over 10 seconds to answer", new IllegalStateException());
    }
}
