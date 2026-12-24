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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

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
    /** What got past {@link #blockBatchesWith}. */
    private final List<Long> arrived = new ArrayList<>();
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
        // The forum refuses a batch from another instance than the one it gave the lease to.
        Assertions.assertTrue(Set.of("libertybans " + INSTANCE).containsAll(this.forum.punishmentSenders), this.forum.punishmentSenders::toString);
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

        Assertions.assertEquals("Steve", sent().getFirst().liftedByName(), "a later report without a name doesn't clear it");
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
        this.registry.released(PLAYER, STAFF, NOW.minusSeconds(100), "Alt", null);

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
        this.registry.released(PLAYER, STAFF, NOW.minusSeconds(10), "Alt", null);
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
        this.forum.lease = PunishmentLease.Refused::new;
        this.registry.changed(FakePunishmentSource.ban(1));
        this.forum.punishmentResults = record -> new PunishmentResult.StoreFailed();

        Assertions.assertTrue(this.sync.run(() -> false));
        Assertions.assertTrue(this.sync.run(() -> false));
        Assertions.assertFalse(this.sync.run(() -> false));
        this.sync.run(() -> false);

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
        Assertions.assertEquals(List.of(false, false, true),
                this.forum.punishmentBatches.stream().map(PunishmentBatch::historyEnd).toList());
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
            public boolean hasOne(@NotNull UUID player) {
                return false;
            }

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
        this.registry.released(PLAYER, STAFF, NOW, "Alt", null);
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
        cycle();
        this.forum.leaseLabels.clear();
        this.source.failure = unavailable();
        Assertions.assertThrows(PunishmentSource.Unavailable.class, () -> this.sync.run(() -> false));
        Assertions.assertThrows(PunishmentSource.Unavailable.class, () -> this.sync.run(() -> false));
        Assertions.assertThrows(PunishmentSource.Unavailable.class, () -> this.sync.run(() -> false));
        Assertions.assertEquals(1, this.forum.leaseLabels.size());
        Assertions.assertEquals(PunishmentSyncStatus.State.WAITING, this.sync.status().state(), "another server may be syncing");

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

    // The minute check

    @Test
    void eachDifferenceIsSentOnce() {
        this.source.addActive(List.of(ban(1), withReason(ban(2), "New"), ban(3)));      // 3 isn't on the forum
        this.source.addHistory(List.of(ban(4)));                                        // lifted: in history, not active
        this.forum.open = List.of(open(1, "Griefing"), open(2, "Old"), open(4, "Griefing"), open(5, "Griefing")); // 5 was expunged
        caughtUp();

        Assertions.assertFalse(this.sync.run(() -> false));

        PunishmentBatch sent = this.forum.punishmentBatches.getLast();
        Assertions.assertEquals(Map.of(2L, false, 3L, false, 4L, true), sent.punishments().stream()
                .collect(Collectors.toMap(PunishmentRecord::id, PunishmentRecord::lifted)));
        Assertions.assertEquals(List.of(5L), sent.removed());

        this.forum.punishmentBatches.clear();
        this.clock.advance(Duration.ofMinutes(1));
        this.sync.run(() -> false);
        Assertions.assertEquals(List.of(), this.forum.punishmentBatches);
        Assertions.assertEquals(1, this.forum.openCalls);
    }

    @Test
    void anEmptyDatabaseRemovesNothing() {
        this.forum.open = LongStream.rangeClosed(1, 20).mapToObj(id -> open(id, "Griefing")).toList();
        caughtUp();

        this.sync.run(() -> false);

        Assertions.assertEquals(List.of(), this.forum.punishmentBatches);
        Assertions.assertTrue(this.sync.status().removalsHeld());
        Assertions.assertEquals(1, this.log.count(Level.WARNING));
    }

    @ParameterizedTest
    @CsvSource({"19, 19, 19", "20, 40, 20", "21, 40, 0"})
    void removalsAreHeldFromTwentyWhenOverHalfAreGone(int gone, int total, int removed) {
        this.source.addActive(bans(gone + 1, total));
        this.forum.open = LongStream.rangeClosed(1, total).mapToObj(id -> open(id, "Griefing")).toList();
        caughtUp();

        this.sync.run(() -> false);

        Assertions.assertEquals(LongStream.rangeClosed(1, removed).boxed().toList(), removedIds());
        Assertions.assertEquals(removed == 0, this.sync.status().removalsHeld());
    }

    @Test
    void anEndDateDifferingByLessThanASecondIsNotAChange() {
        Instant end = NOW.plusSeconds(5000);
        this.source.addActive(List.of(record(1, PunishmentType.BAN, "Spam", NOW.minusSeconds(500), end.plusMillis(999)),
                record(2, PunishmentType.BAN, "Spam", NOW.minusSeconds(400), end.plusSeconds(1)),
                record(3, PunishmentType.BAN, "Spam", NOW.minusSeconds(300), null)));
        this.forum.open = LongStream.rangeClosed(1, 3)
                .mapToObj(id -> new OpenPunishment(id, PunishmentType.BAN, "Spam", end)).toList();
        caughtUp();

        this.sync.run(() -> false);

        Assertions.assertEquals(List.of(2L, 3L), sentIds());
    }

    @Test
    void aDeportationKnownHereAsAMuteIsComparedByItsEndAlone() {
        PunishmentRecord mute = record(1, PunishmentType.MUTE, "Deportation: Alt", NOW.minusSeconds(500), NOW.plusSeconds(5000));
        this.source.addActive(List.of(mute));
        this.forum.open = List.of(new OpenPunishment(1, PunishmentType.DEPORTATION, "Alt", NOW.plusSeconds(5000)));
        caughtUp();
        this.sync.run(() -> false);
        Assertions.assertEquals(List.of(), this.forum.punishmentBatches);

        this.source.history.set(0, record(1, PunishmentType.MUTE, "Deportation: Alt", NOW.minusSeconds(500), null));
        nextCheck();
        Assertions.assertEquals(List.of(1L), sentIds());

        nextCheck();
        Assertions.assertEquals(List.of(1L), sentIds(), "the forum keeps its label and reason, so there is nothing to send again");
    }

    @Test
    void aMuteNowLabelledADeportationIsAChange() {
        this.registry.labeller(this.labeller);
        this.source.addActive(List.of(deportationMute(1, NOW.minusSeconds(500))));
        this.forum.open = List.of(new OpenPunishment(1, PunishmentType.MUTE, FakeLabeller.PREFIX + "Alt", null));
        caughtUp();

        this.sync.run(() -> false);

        Assertions.assertEquals(List.of(deportationMute(1, NOW.minusSeconds(500)).asDeportation("Alt", null)), sent());
    }

    @Test
    void deportationsPastTheFirstFiftyKeepTheirLabel() {
        this.registry.labeller(this.labeller);
        this.labeller.deportedNow.add(PLAYER);
        this.source.addActive(LongStream.rangeClosed(1, 60)
                .mapToObj(id -> record(id, PunishmentType.MUTE, "Reworded", NOW.minusSeconds(500), null)).toList());
        caughtUp();

        this.sync.run(() -> false);
        this.sync.run(() -> false);

        Assertions.assertEquals(60, sentIds().size());
        Assertions.assertTrue(sent().stream().allMatch(record -> record.type() == PunishmentType.DEPORTATION));
    }

    @Test
    void aPunishmentThatRunsOutLeavesTheWorkingCopyWithoutARequest() {
        Instant end = NOW.plusSeconds(70);
        this.source.addHistory(List.of(record(1, PunishmentType.BAN, "Spam", NOW.minusSeconds(500), end)));
        this.source.activeIds.add(1L);
        this.forum.open = List.of(new OpenPunishment(1, PunishmentType.BAN, "Spam", end));
        caughtUp();
        this.sync.run(() -> false);

        this.source.activeIds.clear();
        this.clock.advance(Duration.ofSeconds(70));
        this.sync.run(() -> false);

        Assertions.assertEquals(List.of(), this.forum.punishmentBatches);
        Assertions.assertEquals(List.of(), this.source.found, "nothing is missing, so nothing is looked up");
    }

    @Test
    void anOpenPunishmentAboutToEndIsNotSentAsLifted() {
        Instant end = NOW.plusSeconds(59);
        this.source.addHistory(List.of(record(1, PunishmentType.BAN, "Spam", NOW.minusSeconds(500), end)));
        this.forum.open = List.of(new OpenPunishment(1, PunishmentType.BAN, "Spam", end));
        caughtUp();

        this.sync.run(() -> false);

        Assertions.assertEquals(List.of(List.of(1L)), this.source.found);
        Assertions.assertEquals(List.of(), this.forum.punishmentBatches);
    }

    @Test
    void aPunishmentShortenedToAnEndThatHasPassedIsSentWithThatEnd() {
        PunishmentRecord shortened = record(1, PunishmentType.BAN, "Spam", NOW.minusSeconds(500), NOW.minusSeconds(10));
        this.source.addHistory(List.of(shortened));
        this.forum.open = List.of(new OpenPunishment(1, PunishmentType.BAN, "Spam", null));
        caughtUp();

        this.sync.run(() -> false);
        nextCheck();

        Assertions.assertEquals(List.of(shortened), sent());
    }

    @Test
    void manyChangesGoFiftyACycle() {
        this.source.addActive(bans(1, 120));
        this.forum.open = LongStream.rangeClosed(1, 120).mapToObj(id -> open(id, "Old")).toList();
        caughtUp();

        Assertions.assertTrue(this.sync.run(() -> false));
        Assertions.assertTrue(this.sync.run(() -> false));
        Assertions.assertFalse(this.sync.run(() -> false));

        Assertions.assertEquals(List.of(50, 50, 20), this.forum.punishmentBatches.stream().map(b -> b.punishments().size()).toList());
        Assertions.assertEquals(120, Set.copyOf(sentIds()).size());
    }

    @Test
    void manyRemovalsGoFiftyACycle() {
        this.source.addActive(bans(61, 200));
        this.forum.open = LongStream.rangeClosed(1, 200).mapToObj(id -> open(id, "Griefing")).toList();
        caughtUp();

        Assertions.assertTrue(this.sync.run(() -> false));
        Assertions.assertFalse(this.sync.run(() -> false));

        Assertions.assertEquals(LongStream.rangeClosed(1, 60).boxed().toList(), removedIds());
    }

    @Test
    void theCheckWaitsUntilHistoryHasCaughtUp() {
        this.source.addActive(bans(1, 120));
        cycle();
        this.clock.advance(Duration.ofMinutes(2));
        cycle();
        Assertions.assertEquals(0, this.forum.openCalls);

        cycle();
        Assertions.assertEquals(1, this.forum.openCalls);
    }

    @Test
    void theNextCheckIsAMinuteLater() {
        this.source.addActive(List.of(ban(1)));
        this.forum.open = List.of(open(1, "Griefing"));
        caughtUp();
        this.sync.run(() -> false);
        this.source.history.set(0, withReason(ban(1), "New"));

        this.clock.advance(Duration.ofSeconds(59));
        this.sync.run(() -> false);
        Assertions.assertEquals(List.of(), this.forum.punishmentBatches);

        this.clock.advance(Duration.ofSeconds(1));
        this.sync.run(() -> false);
        Assertions.assertEquals(List.of(1L), sentIds());
    }

    @Test
    void aRefusedPunishmentIsNotSentAgainByTheNextCheck() {
        this.source.addActive(List.of(ban(1)));
        this.forum.punishmentResults = record -> new PunishmentResult.Refused("craftlink_invalid_punishment");
        caughtUp();

        this.sync.run(() -> false);
        nextCheck();
        this.clock.advance(Duration.ofMinutes(10));
        this.sync.run(() -> false);

        Assertions.assertEquals(List.of(1L), sentIds());
        Assertions.assertEquals(1, this.log.count(Level.WARNING));
    }

    @Test
    void onePunishmentThatNeverStoresIsTriedAgainOnlyWithANewOpenList() {
        this.source.addActive(List.of(ban(1)));
        this.forum.punishmentResults = record -> new PunishmentResult.StoreFailed();
        caughtUp();

        Assertions.assertTrue(this.sync.run(() -> false));
        Assertions.assertTrue(this.sync.run(() -> false));
        Assertions.assertFalse(this.sync.run(() -> false));
        nextCheck();
        Assertions.assertEquals(List.of(1L, 1L, 1L), sentIds());

        this.clock.advance(Duration.ofMinutes(10));
        this.sync.run(() -> false);
        this.sync.run(() -> false);
        this.sync.run(() -> false);
        this.sync.run(() -> false);

        Assertions.assertEquals(List.of(1L, 1L, 1L, 1L, 1L, 1L), sentIds());
        Assertions.assertEquals(1, this.log.count(Level.WARNING));
    }

    @Test
    void aBanMadeAfterTheLastListAndSentFromHistoryInTheCycleOfACheckIsNotLifted() {
        caughtUp();
        this.sync.run(() -> false);
        this.source.addActive(List.of(FakePunishmentSource.banAt(1, NOW.plusSeconds(30))));
        this.source.addHistory(List.of(FakePunishmentSource.banAt(2, NOW.minusSeconds(30))));
        this.source.activeIds.add(2L);

        nextCheck();

        Assertions.assertEquals(Map.of(1L, false, 2L, false), sentLifted());
        Assertions.assertEquals(1, this.forum.punishmentBatches.size(), "the check finds them on the forum already");
    }

    @Test
    void aRowThatAppearsOnTheForumLaterAndIsNotInHistoryIsRemovedAfterTenMinutes() {
        caughtUp();
        this.sync.run(() -> false);
        this.forum.open = List.of(open(99, "Griefing"));

        for (int minute = 1; minute < 10; minute++) {
            nextCheck();
        }
        Assertions.assertEquals(List.of(), removedIds());

        nextCheck();
        Assertions.assertEquals(List.of(99L), removedIds());
    }

    @Test
    void aBatchThatThrowsMakesTheNextCheckFetchTheOpenListAgain() {
        this.source.addActive(List.of(ban(1)));
        this.forum.open = List.of(open(5, "Griefing"));
        caughtUp();
        this.forum.punishmentReply = FakeForumApi.failing(ForumException.Kind.UNREACHABLE);
        Assertions.assertThrows(ForumException.class, () -> this.sync.run(() -> false));
        this.forum.punishmentReply = null;
        this.forum.punishmentBatches.clear();

        nextCheck();

        Assertions.assertEquals(2, this.forum.openCalls);
        Assertions.assertEquals(List.of(1L), sentIds());
        Assertions.assertEquals(List.of(5L), removedIds());
    }

    @Test
    void anOutageOfTheSourceMakesTheNextCheckFetchTheOpenListAgain() {
        caughtUp();
        this.sync.run(() -> false);
        this.source.failure = unavailable();
        Assertions.assertThrows(PunishmentSource.Unavailable.class, () -> this.sync.run(() -> false));
        this.source.failure = null;

        nextCheck();

        Assertions.assertEquals(2, this.forum.openCalls, "another server may have held the lease meanwhile");
    }

    @Test
    void onceRemovalsAreHeldTheNextCheckLooksUpOnlyTheFirstFifty() {
        this.forum.open = LongStream.rangeClosed(1, 120).mapToObj(id -> open(id, "Griefing")).toList();
        caughtUp();
        this.sync.run(() -> false);
        Assertions.assertEquals(3, this.source.found.size());

        nextCheck();
        nextCheck();

        Assertions.assertEquals(5, this.source.found.size());
        Assertions.assertTrue(this.sync.status().removalsHeld());
        Assertions.assertEquals(1, this.log.count(Level.WARNING));
        Assertions.assertEquals(List.of(), this.forum.punishmentBatches);
    }

    @Test
    void whenOnlySomePunishmentsComeBackRemovalsStayHeldWithoutAnotherWarning() {
        this.forum.open = LongStream.rangeClosed(1, 120).mapToObj(id -> open(id, "Griefing")).toList();
        caughtUp();
        this.sync.run(() -> false);
        this.source.addHistory(bans(1, 10));
        caughtUp();

        nextCheck();

        Assertions.assertTrue(this.sync.status().removalsHeld());
        Assertions.assertEquals(List.of(), removedIds());
        Assertions.assertEquals(LongStream.rangeClosed(1, 10).boxed().toList(), sentIds());
        Assertions.assertEquals(1, this.log.count(Level.WARNING));
    }

    @Test
    void heldRemovalsClearWhenThePunishmentsAreBack() {
        this.forum.open = LongStream.rangeClosed(1, 120).mapToObj(id -> open(id, "Griefing")).toList();
        caughtUp();
        this.sync.run(() -> false);
        this.source.addActive(bans(2, 120));
        caughtUp();

        nextCheck();

        Assertions.assertFalse(this.sync.status().removalsHeld());
        Assertions.assertEquals(List.of(1L), removedIds());
        Assertions.assertEquals(1, this.log.count(Level.WARNING));
    }

    @Test
    void heldRemovalsClearWhenThePunishmentsAreInHistoryAgainButLifted() {
        this.forum.open = LongStream.rangeClosed(1, 60).mapToObj(id -> open(id, "Griefing")).toList();
        caughtUp();
        this.sync.run(() -> false);
        this.source.addHistory(bans(1, 60));
        caughtUp();

        nextCheck();
        this.sync.run(() -> false);

        Assertions.assertFalse(this.sync.status().removalsHeld());
        Assertions.assertEquals(60, sentIds().size());
        Assertions.assertTrue(sent().stream().allMatch(PunishmentRecord::lifted));
    }

    @Test
    void theOpenListIsFetchedAgainAfterLosingTheLease() {
        caughtUp();
        this.sync.run(() -> false);
        this.forum.lease = PunishmentLease.Refused::new;
        this.sync.run(() -> false);
        caughtUp();

        this.sync.run(() -> false);

        Assertions.assertEquals(2, this.forum.openCalls);
    }

    @Test
    void anOpenListOfTwoPagesIsReadToItsEnd() {
        this.source.addActive(bans(1, 3));
        this.forum.open = List.of(open(1, "Griefing"), open(2, "Griefing"), open(3, "Griefing"));
        this.forum.openPageSize = 2;
        caughtUp();

        this.sync.run(() -> false);

        Assertions.assertEquals(List.of(0L, 2L), this.forum.openAfters);
        Assertions.assertEquals(List.of(), this.forum.punishmentBatches);
    }

    @Test
    void whatAnEventLiftedIsNotSentAgainByTheCheck() {
        this.source.addActive(List.of(ban(1)));
        this.forum.open = List.of(open(1, "Griefing"));
        caughtUp();
        this.sync.run(() -> false);
        this.source.activeIds.clear();
        this.registry.changed(ban(1).asLifted(NOW, null, "Console"));

        nextCheck();

        Assertions.assertEquals(List.of(ban(1).asLifted(NOW, null, "Console")), sent());
    }

    @Test
    void stoppingDuringTheLookUpRemovesNothing() {
        this.source.addActive(bans(61, 200));
        this.forum.open = LongStream.rangeClosed(1, 200).mapToObj(id -> open(id, "Griefing")).toList();
        caughtUp();

        this.sync.run(() -> !this.source.found.isEmpty());

        Assertions.assertEquals(1, this.source.found.size());
        Assertions.assertEquals(List.of(), this.forum.punishmentBatches);
    }

    @Test
    void newSettingsMakeTheNextCycleCheckAgain() {
        caughtUp();
        this.sync.run(() -> false);

        this.sync.forget();
        this.sync.run(() -> false);

        Assertions.assertEquals(2, this.forum.openCalls);
    }

    // Nothing found in history is passed over

    @Test
    void historyWaitsForAPunishmentThatStillWaitsForAName() {
        this.source.addHistory(bans(1, 1));
        this.registry.changed(FakePunishmentSource.ban(1).asLifted(NOW, STAFF, null));

        Assertions.assertTrue(cycle());

        Assertions.assertEquals(List.of(), this.forum.punishmentBatches, "a cursor past it would lose it in a restart");
    }

    @Test
    void theCursorPassesAPunishmentThatWasGivenUpOn() {
        this.source.addActive(bans(1, 60));
        this.forum.punishmentResults = record -> record.id() == 5 ? new PunishmentResult.StoreFailed() : new PunishmentResult.Stored();

        for (int i = 0; i < 6; i++) {
            cycle();
        }

        Assertions.assertTrue(sentIds().contains(60L));
        Assertions.assertEquals(1, this.log.count(Level.WARNING));
    }

    @Test
    void aFullReadDoesNotEndUntilAPunishmentGivenUpOnIsStored() {
        this.source.addHistory(bans(1, 3));
        this.forum.punishmentResults = record -> record.id() == 2 ? new PunishmentResult.StoreFailed() : new PunishmentResult.Stored();
        for (int i = 0; i < 8; i++) {
            cycle();
        }
        Assertions.assertFalse(readEnded(), "the forum would delete its older copy");

        this.forum.punishmentResults = record -> new PunishmentResult.Stored();
        this.clock.advance(Duration.ofMinutes(10));
        cycle();
        cycle();

        Assertions.assertEquals(2, sentIds().getLast());
        Assertions.assertTrue(sent().getLast().lifted());
        Assertions.assertTrue(readEnded());
    }

    @Test
    void aPunishmentGivenUpOnAndSinceExpungedNoLongerHoldsUpTheRead() {
        this.source.addHistory(bans(1, 1));
        this.forum.punishmentResults = record -> new PunishmentResult.StoreFailed();
        for (int i = 0; i < 5; i++) {
            cycle();
        }
        Assertions.assertFalse(readEnded());

        this.source.history.clear();
        this.clock.advance(Duration.ofMinutes(10));
        cycle();
        cycle();

        Assertions.assertTrue(readEnded());
    }

    // A forum that fails only for punishments

    @Test
    void aForumErrorHoldsUpOnlyThePunishmentsAndIsTriedAgainAfterAMinute() {
        this.registry.changed(FakePunishmentSource.ban(1));
        this.forum.lease = FakeForumApi.failing(ForumException.Kind.SERVER_ERROR);

        Assertions.assertFalse(this.sync.run(() -> false));
        this.registry.changed(FakePunishmentSource.ban(2));
        Assertions.assertFalse(this.sync.run(() -> false));
        Assertions.assertEquals(1, this.forum.leaseLabels.size());
        Assertions.assertEquals(PunishmentSyncStatus.State.FORUM_ERROR, this.sync.status().state());
        this.clock.advance(Duration.ofMinutes(1));
        this.sync.run(() -> false);
        Assertions.assertEquals(2, this.forum.leaseLabels.size());
        Assertions.assertEquals(1, this.log.count(Level.WARNING));

        this.forum.lease = PunishmentLease.Refused::new;
        this.clock.advance(Duration.ofMinutes(1));
        this.sync.run(() -> false);

        Assertions.assertEquals(List.of(1L, 2L), sentIds());
    }

    @Test
    void newSettingsEndTheWaitAfterAForumError() {
        this.forum.lease = FakeForumApi.failing(ForumException.Kind.BAD_RESPONSE);
        this.sync.run(() -> false);

        this.sync.forget();
        this.sync.run(() -> false);

        Assertions.assertEquals(2, this.forum.leaseLabels.size());
    }

    @Test
    void aPunishmentThatAFirewallBlocksIsLeftOutAndTheRestArrive() {
        this.source.addActive(bans(1, 5));
        blockBatchesWith(3);

        cycle();

        Assertions.assertEquals(Set.of(1L, 2L, 4L, 5L), Set.copyOf(this.arrived));
        Assertions.assertFalse(readEnded(), "the forum would delete its older copy of 3");
        Assertions.assertEquals(1, this.log.count(Level.WARNING));
        Assertions.assertTrue(this.log.last().contains("3"), this.log.last());
        nextCheck();
        Assertions.assertEquals(4, this.arrived.size(), "it isn't tried again by the check");
    }

    @Test
    void aBlockedPunishmentArrivesOnceTheFirewallAllowsItAndTheReadEnds() {
        this.source.addActive(bans(1, 5));
        blockBatchesWith(3);
        cycle();
        this.forum.punishmentGate = batch -> { };

        this.clock.advance(Duration.ofMinutes(10));
        cycle();
        cycle();

        Assertions.assertEquals(3L, sentIds().getLast());
        Assertions.assertTrue(readEnded());
    }

    @Test
    void aBlockedPunishmentInAFullPageIsFoundInAFewRequests() {
        this.source.addActive(bans(1, 50));
        blockBatchesWith(33);

        cycle();

        Assertions.assertEquals(49, Set.copyOf(this.arrived).size());
        Assertions.assertTrue(this.forum.punishmentBatches.size() <= 16, () -> this.forum.punishmentBatches.size() + " requests");
    }

    @Test
    void whatWasFoundBlockedIsRememberedWhenTheForumThenGoesDown() {
        this.source.addActive(bans(1, 4));
        blockBatchesWith(2);
        Consumer<PunishmentBatch> firewall = this.forum.punishmentGate;
        this.forum.punishmentGate = batch -> {
            if (batch.punishments().stream().allMatch(record -> record.id() > 2)) {
                throw new ForumException(ForumException.Kind.UNREACHABLE, "HTTP 429");
            }
            firewall.accept(batch);
        };
        Assertions.assertThrows(ForumException.class, this::cycle);
        this.forum.punishmentGate = firewall;
        this.forum.punishmentBatches.clear();

        cycle();

        Assertions.assertEquals(List.of(1L, 3L, 4L), this.forum.punishmentBatches.getFirst().punishments().stream()
                .map(PunishmentRecord::id).toList());
    }

    @Test
    void anotherServerThatTakesOverAFullReadDoesNotDeleteWhatWasBlocked() {
        this.source.addActive(bans(1, 60));
        blockBatchesWith(3);
        for (int i = 0; i < 4; i++) {
            cycle();
        }
        PunishmentSync next = new PunishmentSync(this.forum, this.registry, INSTANCE, this.clock, this.log.logger);

        for (int i = 0; i < 5; i++) {
            this.forum.lease = this.forum::leaseFromBatches;
            next.run(() -> false);
        }
        Assertions.assertFalse(readEnded(), "it can't know what the last holder gave up on");

        this.forum.punishmentGate = batch -> { };
        this.clock.advance(Duration.ofMinutes(10));
        next.run(() -> false);
        next.run(() -> false);
        Assertions.assertTrue(readEnded());
    }

    @Test
    void aPunishmentStoredAfterBeingGivenUpOnIsPartOfTheNextFullRead() {
        this.source.addHistory(bans(1, 3));
        blockBatchesWith(3);
        cycle();
        this.forum.punishmentGate = batch -> { };
        this.registry.changed(ban(3).asLifted(NOW, null, "Steve"));
        cycle();
        this.forum.punishmentBatches.clear();

        this.forum.lease = () -> new PunishmentLease.Granted(null, true);
        this.sync.run(() -> false);

        Assertions.assertEquals(List.of(1L, 2L, 3L), sentIds());
    }

    @Test
    void aLiftThatWasGivenUpOnKeepsWhoLiftedIt() {
        this.source.addHistory(bans(1, 3));
        this.registry.changed(ban(3).asLifted(NOW, null, "Steve"));
        blockBatchesWith(3);
        for (int i = 0; i < 4; i++) {
            cycle();
            this.clock.advance(Duration.ofMinutes(1));
        }
        this.forum.punishmentGate = batch -> { };
        this.forum.punishmentBatches.clear();

        this.clock.advance(Duration.ofMinutes(10));
        cycle();
        cycle();

        Assertions.assertEquals(List.of("Steve"), sent().stream().filter(record -> record.id() == 3)
                .map(PunishmentRecord::liftedByName).distinct().toList());
    }

    @Test
    void aReleaseIsNotRecordedOnADeportationWithAnotherReasonOrEnd() {
        this.registry.labeller(this.labeller);
        this.source.names.put(STAFF, "Steve");
        this.forum.lease = PunishmentLease.Refused::new;
        this.source.addHistory(List.of(deportationMute(1, NOW.minusSeconds(900))));
        this.registry.released(PLAYER, STAFF, NOW, "Another reason", null);
        this.registry.released(PLAYER, STAFF, NOW, "Alt", NOW.plusSeconds(500));

        this.sync.run(() -> false);

        Assertions.assertEquals(List.of(), sentIds());
    }

    @Test
    void aSingleBlockedPunishmentIsGivenUpAfterThreeTries() {
        this.forum.lease = PunishmentLease.Refused::new;
        this.registry.changed(ban(3));
        blockBatchesWith(3);

        for (int i = 0; i < 5; i++) {
            this.sync.run(() -> false);
            this.clock.advance(Duration.ofMinutes(1));
        }

        Assertions.assertEquals(List.of(3L, 3L, 3L), sentIds());
        this.registry.changed(ban(4));
        this.sync.run(() -> false);
        Assertions.assertEquals(List.of(4L), this.arrived);
    }

    @Test
    void whenEveryBatchIsTurnedDownNothingIsGivenUpAtOnce() {
        this.source.addActive(bans(1, 3));
        this.forum.punishmentGate = batch -> {
            throw new ForumException(ForumException.Kind.BAD_RESPONSE, "HTTP 403");
        };
        cycle();
        this.forum.punishmentGate = batch -> { };
        this.clock.advance(Duration.ofMinutes(1));
        this.forum.punishmentBatches.clear();

        cycle();

        Assertions.assertEquals(List.of(1L, 2L, 3L), sentIds());
    }

    // Holds and releases

    @Test
    void aPunishmentLiftedWhileRemovalsAreHeldStillArrives() {
        this.source.addActive(bans(61, 100));
        this.forum.open = LongStream.rangeClosed(1, 100).mapToObj(id -> open(id, "Griefing")).toList();
        caughtUp();
        this.sync.run(() -> false);
        Assertions.assertTrue(this.sync.status().removalsHeld());

        this.source.activeIds.remove(100L);
        nextCheck();

        Assertions.assertEquals(Map.of(100L, true), sentLifted());
        Assertions.assertTrue(this.sync.status().removalsHeld());
        Assertions.assertEquals(List.of(), removedIds());
    }

    @Test
    void aReleaseWithoutAMuteOfItsOwnLeavesADeportationThatRanOutAlone() {
        this.registry.labeller(this.labeller);
        this.source.names.put(STAFF, "Steve");
        this.forum.lease = PunishmentLease.Refused::new;
        this.source.addHistory(List.of(record(1, PunishmentType.MUTE, FakeLabeller.PREFIX + "Alt",
                NOW.minusSeconds(900), NOW.minusSeconds(300))));
        this.registry.released(PLAYER, STAFF, NOW, "Alt", null);

        this.sync.run(() -> false);

        Assertions.assertEquals(List.of(), sentIds());
    }

    @Test
    void aReleaseWhoseMuteIsNotRecognisedLeavesAnOlderDeportationAlone() {
        this.registry.labeller(this.labeller);
        this.source.names.put(STAFF, "Steve");
        this.forum.lease = PunishmentLease.Refused::new;
        this.source.addHistory(List.of(deportationMute(1, NOW.minusSeconds(900)),
                record(2, PunishmentType.MUTE, "Reworded by staff", NOW.minusSeconds(100), null)));
        this.registry.released(PLAYER, STAFF, NOW, "Alt", null);

        this.sync.run(() -> false);

        Assertions.assertEquals(List.of(), sentIds());
    }

    /** A firewall in front of the forum that turns down every batch with this punishment in it. */
    private void blockBatchesWith(long id) {
        this.forum.punishmentGate = batch -> {
            if (batch.punishments().stream().anyMatch(record -> record.id() == id)) {
                throw new ForumException(ForumException.Kind.BAD_RESPONSE, "HTTP 403");
            }
            batch.punishments().forEach(record -> this.arrived.add(record.id()));
        };
    }

    private boolean readEnded() {
        return this.forum.leaseFromBatches() instanceof PunishmentLease.Granted lease && !lease.fullRead();
    }

    /** Leases with a cursor at the end of history as it is now, and no full read. */
    private void caughtUp() {
        HistoryCursor end = this.source.history.isEmpty() ? new HistoryCursor(NOW.minusSeconds(1000), 0)
                : new HistoryCursor(this.source.history.getLast().startedAt(), this.source.history.getLast().id());
        this.forum.lease = () -> new PunishmentLease.Granted(end, false);
    }

    /** Runs a cycle a minute later, when the next check is due. */
    private void nextCheck() {
        this.clock.advance(Duration.ofMinutes(1));
        this.sync.run(() -> false);
    }

    private @NotNull List<Long> removedIds() {
        return this.forum.punishmentBatches.stream().flatMap(batch -> batch.removed().stream()).toList();
    }

    private static @NotNull PunishmentRecord ban(long id) {
        return FakePunishmentSource.ban(id);
    }

    private static @NotNull PunishmentRecord withReason(@NotNull PunishmentRecord record, @NotNull String reason) {
        return FakePunishmentSource.record(record.id(), record.type(), record.player(), reason, record.startedAt(), record.endsAt());
    }

    private static @NotNull OpenPunishment open(long id, @NotNull String reason) {
        return new OpenPunishment(id, PunishmentType.BAN, reason, null);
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
