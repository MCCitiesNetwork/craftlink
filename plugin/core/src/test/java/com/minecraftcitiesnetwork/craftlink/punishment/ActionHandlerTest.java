package com.minecraftcitiesnetwork.craftlink.punishment;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.minecraftcitiesnetwork.craftlink.MutableClock;
import com.minecraftcitiesnetwork.craftlink.RecordingLog;
import com.minecraftcitiesnetwork.craftlink.Stopping;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import com.minecraftcitiesnetwork.craftlink.job.JobOutcome;
import com.minecraftcitiesnetwork.craftlink.punishment.ActionAnswer.Code;
import com.minecraftcitiesnetwork.craftlink.punishment.ActionAnswer.Refusal;
import com.minecraftcitiesnetwork.craftlink.punishment.ActionAnswer.Warning;
import com.minecraftcitiesnetwork.craftlink.punishment.DeportationAnswer.Outcome;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.logging.Level;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class ActionHandlerTest {

    private static final Instant NOW = FakePunishmentSource.NOW;
    private static final UUID PLAYER = new UUID(7, 7);
    private static final long ID = 41;
    private static final String EMOJI = "\uD83D\uDE00";

    private final MutableClock clock = new MutableClock(NOW);
    private final RecordingLog log = new RecordingLog();
    private final PunishmentRegistry registry = new PunishmentRegistry();
    private final FakePunishmentSource source = new FakePunishmentSource();
    private final FakePunishmentActor actor = new FakePunishmentActor(this.source);
    private final FakeDeportationActor deportations = new FakeDeportationActor();
    private final FakeLabeller labeller = new FakeLabeller();
    private Set<String> offered = Set.of("punishment", "deportation");
    private final ActionHandler handler = new ActionHandler(this.registry, () -> this.offered, this.clock, this.log.logger);

    @BeforeEach
    void register() {
        this.registry.source(this.source);
        this.registry.punishmentActor(this.actor);
        this.registry.deportationActor(this.deportations);
        this.registry.labeller(this.labeller);
    }

    // Lifting

    @Test
    void aLiftedBanIsAnsweredDone() {
        active(PunishmentType.BAN, "Griefing", null);

        ActionAnswer answer = answered(lift("ban"));

        assertDone(answer);
        Assertions.assertTrue(answer.now().lifted());
        Assertions.assertEquals("Griefing", answer.now().reason());
        Assertions.assertEquals(List.of("lift BAN 41"), this.actor.writes);
        Assertions.assertTrue(this.source.activeIds.isEmpty());
    }

    @Test
    void anInactiveOneIsAlreadyLifted() {
        past(PunishmentType.BAN, "Griefing", null);

        ActionAnswer answer = answered(lift("ban"));

        Assertions.assertEquals(Code.ALREADY_LIFTED, answer.code());
        Assertions.assertNull(answer.refusal());
        Assertions.assertTrue(answer.now().lifted());
    }

    @Test
    void aMuteFoundAlreadyLiftedIsLiftedOnceMoreForThisServersOwnCopy() {
        // The first try may have ended here without this server's cache hearing of it.
        past(PunishmentType.MUTE, "Spam", null);
        this.actor.beforeWrite = FakePunishmentActor::noAnswer;

        Assertions.assertEquals(Code.ALREADY_LIFTED, answered(lift("mute")).code());
        Assertions.assertEquals(List.of("lift MUTE 41"), this.actor.writes);
    }

    @Test
    void anExpiredOneIsRefused() {
        past(PunishmentType.BAN, "Griefing", NOW);

        ActionAnswer answer = answered(lift("ban"));

        assertRefused(Refusal.EXPIRED, answer);
        Assertions.assertFalse(answer.now().lifted());
    }

    @Test
    void anExpungedOneIsNotFound() {
        ActionAnswer answer = answered(lift("ban"));

        assertRefused(Refusal.NOT_FOUND, answer);
        Assertions.assertNull(answer.now());
    }

    @Test
    void anotherPlayersPunishmentIsNotFound() {
        this.source.addActive(List.of(FakePunishmentSource.record(ID, PunishmentType.BAN, UUID.randomUUID(), "Griefing", NOW, null)));

        assertRefused(Refusal.NOT_FOUND, answered(lift("ban")));
        Assertions.assertEquals(List.of(), this.actor.writes);
    }

    @Test
    void aPunishmentOfAnotherTypeIsNotFound() {
        active(PunishmentType.WARN, "Griefing", null);

        assertRefused(Refusal.NOT_FOUND, answered(lift("ban")));
        Assertions.assertEquals(List.of(), this.actor.writes);
    }

    @Test
    void oneLiftedByAnotherServerMeanwhileIsAlreadyLifted() {
        active(PunishmentType.BAN, "Griefing", null);
        this.actor.beforeWrite = this.source.activeIds::clear;

        Assertions.assertEquals(Code.ALREADY_LIFTED, answered(lift("ban")).code());
    }

    @Test
    void aKickCantBeLifted() {
        assertRefused(Refusal.INVALID, answered(lift("kick")));
    }

    // Changing

    @Test
    void aChangeSetsOnlyWhatWasAskedAndAnswersWithWhatItIsNow() {
        active(PunishmentType.BAN, "Griefing", NOW.plusSeconds(500));

        ActionAnswer answer = answered(change("ban", reason("Griefing"), reason("Griefing at spawn")));

        assertDone(answer);
        Assertions.assertEquals("Griefing at spawn", answer.now().reason());
        Assertions.assertEquals(NOW.plusSeconds(500), answer.now().endsAt());
        Assertions.assertFalse(answer.now().lifted());
    }

    @Test
    void anEndCanBecomePermanentAndBack() {
        active(PunishmentType.BAN, "Griefing", NOW.plusSeconds(500));

        Assertions.assertNull(answered(change("ban", end(NOW.plusSeconds(500)), end(null))).now().endsAt());
        Assertions.assertEquals(NOW.plusSeconds(900),
                answered(change("ban", end(null), end(NOW.plusSeconds(900)))).now().endsAt());
    }

    @Test
    void aLiftedPunishmentIsNeverChanged() {
        // LibertyBans would change it, and enforce it again on an online player.
        past(PunishmentType.BAN, "Griefing", null);

        ActionAnswer answer = answered(change("ban", reason("Griefing"), reason("Other")));

        Assertions.assertEquals(Code.ALREADY_LIFTED, answer.code());
        Assertions.assertEquals(List.of(), this.actor.writes);
    }

    @Test
    void aChangeAgainstOtherValuesIsRefused() {
        active(PunishmentType.BAN, "Changed in game", NOW.plusSeconds(500));

        ActionAnswer answer = answered(change("ban", reason("Griefing"), reason("Griefing at spawn")));

        assertRefused(Refusal.CHANGED_SINCE, answer);
        Assertions.assertEquals("Changed in game", answer.now().reason());
        Assertions.assertEquals(List.of(), this.actor.writes);
    }

    @Test
    void onlyTheChangedFieldsAreCompared() {
        active(PunishmentType.BAN, "Changed in game", NOW.plusSeconds(500));

        assertDone(answered(change("ban", end(NOW.plusSeconds(500)), end(null))));
    }

    @Test
    void endsAreComparedInWholeSeconds() {
        active(PunishmentType.BAN, "Griefing", NOW.plusSeconds(500).plusMillis(300));

        assertDone(answered(change("ban", end(NOW.plusSeconds(500)), end(null))));
    }

    @Test
    void aChangeAlreadyMadeIsDone() {
        active(PunishmentType.BAN, "New", null);

        assertDone(answered(change("ban", reason("Old"), reason("New"))));
        Assertions.assertEquals(List.of(), this.actor.writes);
    }

    @Test
    void aDeportationsChangeAlreadyMadeIsStillSentOn() {
        // So Deportation can repair a mute left with the old text.
        deportationMute("New", null);

        assertDone(answered(change("deportation", reason("Old"), reason("New"))));
        Assertions.assertEquals(1, this.deportations.requests.size());
    }

    @ParameterizedTest
    @ValueSource(strings = {"plain", "surrogate"})
    void aShortenedReasonCountsAsTheWholeOne(@NotNull String kind) {
        // A pair across the cut would be split at 172, so Deportation cuts one earlier.
        String whole = kind.equals("plain") ? "a".repeat(200) : "a".repeat(171) + EMOJI + "b".repeat(30);
        deportationMute(whole.substring(0, kind.equals("plain") ? 172 : 171) + "…", null);

        assertDone(answered(change("deportation", reason(whole), reason("New"))));
    }

    @Test
    void anotherReasonWithTheSameStartIsNotTheWholeOne() {
        deportationMute("a".repeat(172) + "…", null);
        assertRefused(Refusal.CHANGED_SINCE, answered(change("deportation", reason("a".repeat(173)), reason("New"))));
    }

    @Test
    void aBansReasonIsNeverTakenAsShortened() {
        active(PunishmentType.BAN, "a".repeat(172) + "…", null);

        assertRefused(Refusal.CHANGED_SINCE, answered(change("ban", reason("a".repeat(200)), reason("New"))));
    }

    /** The forum may still have the mute's end, which LibertyBans works out just before or after Deportation does. */
    @Test
    void aDeportationsEndMayBeAFewSecondsOffItsMutes() {
        deportationMute("Alt account", NOW.plusSeconds(500));

        assertDone(answered(change("deportation", end(NOW.plusSeconds(499)), end(null))));
        assertRefused(Refusal.CHANGED_SINCE, answered(change("deportation", end(NOW.plusSeconds(440)), end(null))));
    }

    @Test
    void aBansEndIsComparedToTheSecond() {
        active(PunishmentType.BAN, "Griefing", NOW.plusSeconds(500));

        assertRefused(Refusal.CHANGED_SINCE, answered(change("ban", end(NOW.plusSeconds(499)), end(null))));
    }

    // Unclear answers

    @Test
    void aTimeoutIsSettledByReadingAgain() {
        active(PunishmentType.BAN, "Griefing", null);
        this.actor.afterWrite = FakePunishmentActor::noAnswer;

        assertDone(answered(change("ban", reason("Griefing"), reason("New"))));
        assertDone(answered(lift("ban")));
    }

    @Test
    void aTimeoutThatCantBeSettledIsLeft() {
        active(PunishmentType.BAN, "Griefing", null);
        this.actor.afterWrite = () -> {
            this.actor.beforeRead = FakePunishmentActor::noAnswer;
            FakePunishmentActor.noAnswer();
        };

        Assertions.assertSame(JobOutcome.LEFT, handle(lift("ban")));
    }

    @Test
    void aWriteThatMayStillLandIsLeftRatherThanCalledFailed() {
        active(PunishmentType.BAN, "Griefing", null);
        this.actor.beforeWrite = FakePunishmentActor::noAnswer;

        Assertions.assertSame(JobOutcome.LEFT, handle(lift("ban")));
        Assertions.assertSame(JobOutcome.LEFT, handle(change("ban", reason("Griefing"), reason("New"))));
    }

    @Test
    void aSourceThatDoesntAnswerLeavesTheAction() {
        active(PunishmentType.BAN, "Griefing", null);
        this.actor.beforeRead = FakePunishmentActor::noAnswer;

        Assertions.assertSame(JobOutcome.LEFT, handle(lift("ban")));
        Assertions.assertEquals(List.of(), this.actor.writes);
    }

    @Test
    void oneSlowActionDoesNotHoldUpTheNext() {
        active(PunishmentType.BAN, "Griefing", null);
        int[] reads = {0};
        this.actor.beforeRead = () -> {
            if (reads[0]++ == 0) {
                FakePunishmentActor.noAnswer();
            }
        };

        List<JobOutcome> outcomes = this.handler.handleAll(List.of(lift("ban"), lift("ban")), () -> true);

        Assertions.assertSame(JobOutcome.LEFT, outcomes.get(0));
        assertDone(Assertions.assertInstanceOf(JobOutcome.Answered.class, outcomes.get(1)).answer());
    }

    @Test
    void aBugOrAMissingClassLeavesTheActionWithAWarning() {
        active(PunishmentType.BAN, "Griefing", null);
        this.actor.beforeRead = () -> {
            throw new NoClassDefFoundError("gone");
        };
        Assertions.assertSame(JobOutcome.LEFT, handle(lift("ban")));
        this.actor.beforeRead = () -> {
            throw new IllegalStateException("bug");
        };
        Assertions.assertSame(JobOutcome.LEFT, handle(lift("ban")));

        Assertions.assertEquals(2, this.log.count(Level.WARNING));
    }

    @Test
    void aStopEscapes() {
        active(PunishmentType.BAN, "Griefing", null);
        this.actor.beforeRead = () -> {
            throw Stopping.now();
        };

        Assertions.assertThrows(CancellationException.class, () -> handle(lift("ban")));
    }

    @Test
    void onceNoMoreMayStartTheRestAreLeft() {
        active(PunishmentType.BAN, "Griefing", null);

        Assertions.assertEquals(List.of(JobOutcome.LEFT), this.handler.handleAll(List.of(lift("ban")), () -> false));
        Assertions.assertEquals(List.of(), this.actor.writes);
    }

    // What this server can't or won't do

    @Test
    void anActionNoLongerOfferedIsLeft() {
        active(PunishmentType.BAN, "Griefing", null);
        this.offered = Set.of();

        Assertions.assertSame(JobOutcome.LEFT, handle(lift("ban")));
        Assertions.assertEquals(List.of(), this.actor.writes);
    }

    @Test
    void anActionWhoseModuleIsGoneIsLeft() {
        deportationMute("Raiding", null);
        this.registry.deportationActor(null);
        Assertions.assertSame(JobOutcome.LEFT, handle(lift("deportation")));
        this.registry.deportationActor(this.deportations);
        this.registry.labeller(null);
        Assertions.assertSame(JobOutcome.LEFT, handle(lift("deportation")));
        this.registry.punishmentActor(null);
        Assertions.assertSame(JobOutcome.LEFT, handle(lift("ban")));
        this.registry.punishmentActor(this.actor);
        this.registry.source(null);
        Assertions.assertSame(JobOutcome.LEFT, handle(lift("ban")));

        Assertions.assertEquals(List.of(), this.actor.writes);
    }

    @Test
    void aJobThisVersionCantReadIsFailedSoAnotherServerMayTry() {
        Job unknown = lift("ban");
        unknown.payload().addProperty("action", "extend");
        Job mixed = new Job(1, "punishment_action", PLAYER, "Notch", lift("deportation").payload());

        Assertions.assertInstanceOf(JobOutcome.Failed.class, handle(unknown));
        Assertions.assertInstanceOf(JobOutcome.Failed.class, handle(mixed));
    }

    @Test
    void badInputIsRefusedNotRetried() {
        active(PunishmentType.BAN, "Griefing", null);
        for (String reason : List.of(" ", "two\nlines", "two\u2028lines", "by %OPERATOR%", "a".repeat(257))) {
            assertRefused(Refusal.INVALID, answered(change("ban", reason("Griefing"), reason(reason))));
        }
        assertRefused(Refusal.INVALID, answered(change("ban", end(null), end(NOW))));
        Assertions.assertEquals(List.of(), this.actor.writes);

        String longest = EMOJI.repeat(256);
        assertDone(answered(change("ban", reason("Griefing"), reason(longest))));
        assertDone(answered(change("ban", reason(longest), reason("100% sure"))));
        assertDone(answered(change("ban", end(null), end(NOW.plusSeconds(1)))));
    }

    @Test
    void aDeportationsReasonIsLimitedInJavaCharacters() {
        // Deportation measures with String.length, where an emoji counts twice.
        deportationMute("Raiding", null);

        assertRefused(Refusal.INVALID, answered(change("deportation", reason("Raiding"), reason(EMOJI.repeat(87)))));
        assertRefused(Refusal.INVALID, answered(change("deportation", reason("Raiding"), reason("a".repeat(174)))));
        Assertions.assertEquals(List.of(), this.deportations.requests);
        assertDone(answered(change("deportation", reason("Raiding"), reason(EMOJI.repeat(86)))));
        assertDone(answered(change("deportation", reason("Raiding"), reason("a".repeat(173)))));
    }

    @Test
    void aMuteCantBeRewordedLikeADeportation() {
        active(PunishmentType.MUTE, "Spam", null);

        assertRefused(Refusal.INVALID, answered(change("mute", reason("Spam"), reason("Deportation: spam"))));
    }

    @Test
    void aMuteThatIsADeportationIsRefused() {
        // By its wording, on a server without Deportation.
        deportationMute("Raiding", null);
        this.registry.labeller(null);
        this.registry.deportationActor(null);
        assertRefused(Refusal.IS_DEPORTATION, answered(lift("mute")));

        // By the labeller, when staff reworded it.
        this.source.history.clear();
        active(PunishmentType.MUTE, "Reworded", null);
        this.registry.labeller(this.labeller);
        this.labeller.deportedNow.add(PLAYER);
        assertRefused(Refusal.IS_DEPORTATION, answered(lift("mute")));
        assertRefused(Refusal.IS_DEPORTATION, answered(change("mute", reason("Reworded"), reason("New"))));

        // By Deportation's own answer, which 2.2.2 gives too.
        this.labeller.deportedNow.clear();
        this.labeller.deported.add(PLAYER);
        assertRefused(Refusal.IS_DEPORTATION, answered(lift("mute")));

        Assertions.assertEquals(List.of(), this.actor.writes);
    }

    @Test
    void aMuteIsLeftWhenDeportationCantSayWhoIsDeported() {
        active(PunishmentType.MUTE, "Spam", null);
        this.labeller.beforeRead = () -> {
            throw new IllegalStateException("closed");
        };

        Assertions.assertSame(JobOutcome.LEFT, handle(lift("mute")));
        Assertions.assertEquals(List.of(), this.actor.writes);
    }

    @Test
    void anOrdinaryMuteIsLifted() {
        active(PunishmentType.MUTE, "Spam", null);

        assertDone(answered(lift("mute")));
    }

    // Lifting a deportation, by Deportation's answer

    @Test
    void aDoneLiftEndsTheMuteThatWasLeft() {
        deported("Raiding", null);
        this.deportations.answer = () -> FakeDeportationActor.answer(Outcome.DONE, Warning.MUTE_NOT_ENDED, Warning.GROUP_NOT_REMOVED);

        ActionAnswer answer = answered(lift("deportation"));

        Assertions.assertEquals(Code.DONE, answer.code());
        Assertions.assertEquals(Set.of(Warning.GROUP_NOT_REMOVED), answer.warnings(), "the mute did end after all");
        Assertions.assertTrue(answer.now().lifted());
        Assertions.assertEquals("Raiding", answer.now().reason());
        Assertions.assertEquals(List.of("lift MUTE 41"), this.actor.writes);
    }

    @Test
    void aDoneLiftWhoseMuteIsGoneTouchesNothing() {
        deported("Raiding", null);
        this.deportations.answer = () -> {
            this.source.activeIds.clear();
            return FakeDeportationActor.answer(Outcome.DONE);
        };

        assertDone(answered(lift("deportation")));
        Assertions.assertEquals(List.of(), this.actor.writes);
    }

    @Test
    void aDoneLiftWhoseMuteCantBeReadIsLeft() {
        deported("Raiding", null);
        this.deportations.answer = () -> {
            this.actor.beforeRead = FakePunishmentActor::noAnswer;
            return FakeDeportationActor.answer(Outcome.DONE);
        };

        Assertions.assertSame(JobOutcome.LEFT, handle(lift("deportation")));
    }

    @ParameterizedTest
    @EnumSource(value = Outcome.class, names = {"NOT_DEPORTED", "OTHER_DEPORTATION"})
    void withoutThisDeportationALiftIsDecidedByTheMute(@NotNull Outcome outcome) {
        deportationMute("Raiding", null);
        this.deportations.answer = () -> FakeDeportationActor.answer(outcome);
        assertDone(answered(lift("deportation")));
        Assertions.assertEquals(List.of("lift MUTE 41"), this.actor.writes);

        this.labeller.deported.add(PLAYER);
        Assertions.assertEquals(Code.ALREADY_LIFTED, answered(lift("deportation")).code());
        Assertions.assertEquals(List.of("lift MUTE 41"), this.actor.writes);
    }

    @Test
    void anUnknownMuteRefusesALiftAndIsLeftAlone() {
        deported("Raiding", null);
        this.deportations.answer = () -> FakeDeportationActor.answer(Outcome.MUTE_UNKNOWN);

        assertRefused(Refusal.MUTE_UNKNOWN, answered(lift("deportation")));
        Assertions.assertEquals(List.of(), this.actor.writes);
    }

    @Test
    void afterFailedTheMuteIsLeftAlone() {
        deported("Raiding", null);
        this.deportations.answer = () -> FakeDeportationActor.answer(Outcome.FAILED);
        assertRefused(Refusal.FAILED, answered(lift("deportation")));

        // Released, but the mute still stands: not lifted, and still not CraftLink's to end.
        this.labeller.deported.clear();
        assertRefused(Refusal.FAILED, answered(lift("deportation")));

        Assertions.assertEquals(List.of(), this.actor.writes);
    }

    @ParameterizedTest
    @EnumSource(value = Outcome.class, names = {"MUTE_NOT_ACTIVE", "RELEASE_PASSED"})
    void anAnswerMeantForAChangeCountsAsAFailedLift(@NotNull Outcome outcome) {
        deported("Raiding", null);
        this.deportations.answer = () -> FakeDeportationActor.answer(outcome);

        assertRefused(Refusal.FAILED, answered(lift("deportation")));
        Assertions.assertEquals(List.of(), this.actor.writes);
    }

    @Test
    void aFailedLiftThatDidWorkIsAlreadyLifted() {
        deported("Raiding", null);
        this.deportations.answer = () -> {
            this.labeller.deported.clear();
            this.source.activeIds.clear();
            return FakeDeportationActor.answer(Outcome.FAILED);
        };

        Assertions.assertEquals(Code.ALREADY_LIFTED, answered(lift("deportation")).code());
        Assertions.assertEquals(List.of(), this.actor.writes);
    }

    @Test
    void aFailedLiftWhoseStateCantBeReadIsLeft() {
        deported("Raiding", null);
        this.deportations.answer = () -> {
            this.labeller.deported.clear();
            this.actor.beforeRead = FakePunishmentActor::noAnswer;
            return FakeDeportationActor.answer(Outcome.FAILED);
        };

        Assertions.assertSame(JobOutcome.LEFT, handle(lift("deportation")));
        Assertions.assertEquals(List.of(), this.actor.writes);
    }

    @Test
    void withoutAnAnswerTheMuteIsLeftAlone() {
        deported("Raiding", null);
        this.deportations.answer = () -> FakeDeportationActor.answer(Outcome.NO_ANSWER);
        Assertions.assertSame(JobOutcome.LEFT, handle(lift("deportation")));
        Assertions.assertSame(JobOutcome.LEFT, handle(change("deportation", reason("Raiding"), reason("New"))));
        this.deportations.answer = () -> {
            throw new IllegalStateException("bug");
        };
        Assertions.assertSame(JobOutcome.LEFT, handle(lift("deportation")));
        this.deportations.answer = () -> {
            throw new NoSuchMethodError("another version");
        };
        Assertions.assertSame(JobOutcome.LEFT, handle(lift("deportation")));

        Assertions.assertEquals(List.of(), this.actor.writes);
    }

    @Test
    void onlyThreeOutcomesEverTouchTheMute() {
        Set<Outcome> touched = EnumSet.noneOf(Outcome.class);
        for (Outcome outcome : Outcome.values()) {
            this.source.history.clear();
            this.actor.writes.clear();
            deported("Raiding", null);
            this.deportations.answer = () -> FakeDeportationActor.answer(outcome);
            handle(lift("deportation"));
            if (!this.actor.writes.isEmpty()) {
                touched.add(outcome);
            }
        }

        Assertions.assertEquals(EnumSet.of(Outcome.DONE, Outcome.NOT_DEPORTED, Outcome.OTHER_DEPORTATION), touched);
    }

    @Test
    void aDeportationLiftedBeforeIsNotSentOn() {
        past(PunishmentType.MUTE, "Deportation: Raiding", null);

        ActionAnswer answer = answered(lift("deportation"));

        Assertions.assertEquals(Code.ALREADY_LIFTED, answer.code());
        Assertions.assertEquals("Raiding", answer.now().reason());
        Assertions.assertEquals(List.of(), this.deportations.requests);
        Assertions.assertEquals(List.of(), this.actor.writes);
    }

    @Test
    void aDeportationWhoseMuteWasEndedInGameIsStillLifted() {
        deported("Raiding", null);
        this.source.activeIds.clear();

        assertDone(answered(lift("deportation")));
        Assertions.assertEquals(1, this.deportations.requests.size());
    }

    // Changing a deportation, by Deportation's answer

    @Test
    void aDoneChangeIsDoneWithItsWarnings() {
        deported("Raiding", null);
        this.deportations.answer = () -> FakeDeportationActor.answer(Outcome.DONE, Warning.MUTE_NOT_UPDATED);
        Instant end = NOW.plus(Duration.ofDays(3));

        ActionAnswer answer = answered(change("deportation", end(null), end(end)));

        Assertions.assertEquals(Code.DONE, answer.code());
        Assertions.assertEquals(Set.of(Warning.MUTE_NOT_UPDATED), answer.warnings());
        Assertions.assertEquals("Raiding", answer.now().reason());
        Assertions.assertEquals(end, answer.now().endsAt());
        Assertions.assertEquals(List.of(), this.actor.writes, "the mute is Deportation's to change");
    }

    /** Another server may have changed the rest a moment ago, which this one knows only once Deportation has answered. */
    @Test
    void aDoneChangeIsAnsweredWithWhatDeportationHasThen() {
        deported("Raiding", null);
        this.deportations.answer = () -> {
            this.source.history.clear();
            deported("Raiding the town", null);
            return FakeDeportationActor.answer(Outcome.DONE);
        };
        Instant end = NOW.plus(Duration.ofDays(3));

        ActionAnswer answer = answered(change("deportation", end(null), end(end)));

        Assertions.assertEquals("Raiding the town", answer.now().reason());
        Assertions.assertEquals(end, answer.now().endsAt());
    }

    @Test
    void aDoneChangeStaysDoneWhenTheMuteCantBeReadAgain() {
        deported("Raiding", null);
        this.deportations.answer = () -> {
            this.actor.beforeRead = FakePunishmentActor::noAnswer;
            return FakeDeportationActor.answer(Outcome.DONE);
        };

        ActionAnswer answer = answered(change("deportation", reason("Raiding"), reason("New")));

        Assertions.assertEquals(Code.DONE, answer.code());
        Assertions.assertEquals("New", answer.now().reason());
    }

    @Test
    void theOtherOutcomesRefuseAChange() {
        deported("Raiding", null);
        assertChangeRefused(Outcome.NOT_DEPORTED, Refusal.NOT_DEPORTED);
        assertChangeRefused(Outcome.OTHER_DEPORTATION, Refusal.NOT_DEPORTED);
        assertChangeRefused(Outcome.MUTE_UNKNOWN, Refusal.MUTE_UNKNOWN);
        assertChangeRefused(Outcome.MUTE_NOT_ACTIVE, Refusal.MUTE_NOT_ACTIVE);
        assertChangeRefused(Outcome.RELEASE_PASSED, Refusal.INVALID);
        assertChangeRefused(Outcome.FAILED, Refusal.FAILED);
        Assertions.assertEquals(List.of(), this.actor.writes);
    }

    @Test
    void aFailedChangeWhoseNewValuesAreThereIsDone() {
        deported("Raiding", null);
        this.deportations.answer = () -> {
            this.source.history.clear();
            deportationMute("New", null);
            return FakeDeportationActor.answer(Outcome.FAILED);
        };

        assertDone(answered(change("deportation", reason("Raiding"), reason("New"))));
    }

    private void assertChangeRefused(@NotNull Outcome outcome, @NotNull Refusal refusal) {
        this.deportations.answer = () -> FakeDeportationActor.answer(outcome);
        assertRefused(refusal, answered(change("deportation", reason("Raiding"), reason("New"))));
    }

    private static void assertDone(@NotNull ActionAnswer answer) {
        Assertions.assertEquals(Code.DONE, answer.code(), answer.toString());
        Assertions.assertEquals(Set.of(), answer.warnings());
    }

    private static void assertRefused(@NotNull Refusal refusal, @NotNull ActionAnswer answer) {
        Assertions.assertEquals(Code.REFUSED, answer.code());
        Assertions.assertEquals(refusal, answer.refusal());
    }

    private void active(@NotNull PunishmentType type, @NotNull String reason, @Nullable Instant endsAt) {
        this.source.addActive(List.of(FakePunishmentSource.record(ID, type, PLAYER, reason, NOW.minusSeconds(600), endsAt)));
    }

    private void past(@NotNull PunishmentType type, @NotNull String reason, @Nullable Instant endsAt) {
        this.source.addHistory(new ArrayList<>(List.of(
                FakePunishmentSource.record(ID, type, PLAYER, reason, NOW.minusSeconds(600), endsAt))));
    }

    private void deportationMute(@NotNull String reason, @Nullable Instant endsAt) {
        active(PunishmentType.MUTE, FakeLabeller.PREFIX + reason, endsAt);
    }

    private void deported(@NotNull String reason, @Nullable Instant endsAt) {
        deportationMute(reason, endsAt);
        this.labeller.deported.add(PLAYER);
    }

    private @NotNull JobOutcome handle(@NotNull Job job) {
        return this.handler.handleAll(List.of(job), () -> true).getFirst();
    }

    private @NotNull ActionAnswer answered(@NotNull Job job) {
        return Assertions.assertInstanceOf(JobOutcome.Answered.class, handle(job)).answer();
    }

    private static @NotNull Job lift(@NotNull String type) {
        return job(type, "lift", new JsonObject(), new JsonObject());
    }

    private static @NotNull Job change(@NotNull String type, @NotNull JsonObject expected, @NotNull JsonObject changes) {
        return job(type, "change", expected, changes);
    }

    private static @NotNull Job job(@NotNull String type, @NotNull String action, @NotNull JsonObject expected, @NotNull JsonObject changes) {
        JsonObject operator = new JsonObject();
        operator.addProperty("name", "Forum Staff");
        operator.add("uuid", JsonNull.INSTANCE);
        JsonObject payload = new JsonObject();
        payload.addProperty("source", "libertybans");
        payload.addProperty("id", ID);
        payload.addProperty("type", type);
        payload.addProperty("action", action);
        payload.add("expected", expected);
        payload.add("changes", changes);
        payload.add("operator", operator);
        return new Job(1, type.equals("deportation") ? "deportation_action" : "punishment_action", PLAYER, "Notch", payload);
    }

    private static @NotNull JsonObject reason(@NotNull String reason) {
        JsonObject edit = new JsonObject();
        edit.addProperty("reason", reason);
        return edit;
    }

    private static @NotNull JsonObject end(@Nullable Instant at) {
        JsonObject edit = new JsonObject();
        edit.add("ends_at", at == null ? JsonNull.INSTANCE : new JsonPrimitive(at.getEpochSecond()));
        return edit;
    }
}
