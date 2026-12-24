package com.minecraftcitiesnetwork.craftlink.deportation;

import com.minecraftcitiesnetwork.craftlink.punishment.ActionAnswer;
import com.minecraftcitiesnetwork.craftlink.punishment.ActionRequest;
import com.minecraftcitiesnetwork.craftlink.punishment.DeportationAnswer;
import com.minecraftcitiesnetwork.craftlink.punishment.Edit;
import com.minecraftcitiesnetwork.craftlink.punishment.End;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentType;
import com.minecraftcitiesnetwork.deportation.api.ActionOperator;
import com.minecraftcitiesnetwork.deportation.api.ActionResult;
import com.minecraftcitiesnetwork.deportation.api.Deportation;
import com.minecraftcitiesnetwork.deportation.api.DeportationActions;
import com.minecraftcitiesnetwork.deportation.api.DeportationApi;
import com.minecraftcitiesnetwork.deportation.api.DeportationChange;
import com.minecraftcitiesnetwork.deportation.api.Release;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class DeportationActionsActorTest {

    private static final UUID NOTCH = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");
    private static final UUID JEB = UUID.fromString("853c80ef-3c37-49fd-aa49-938b674adae6");
    private static final Instant END = Instant.ofEpochSecond(1_801_353_600);
    private static final Edit NOTHING = new Edit(null, null);

    private final FakeActions actions = new FakeActions();
    private final DeportationActionsActor actor = new DeportationActionsActor(this.actions, new Deported(), Duration.ofMillis(50));

    @ParameterizedTest
    @EnumSource(ActionResult.Outcome.class)
    void everyOutcomeKeepsItsMeaning(ActionResult.Outcome outcome) {
        this.actions.answer(outcome);

        Assertions.assertEquals(outcome.name(), this.actor.act(lift(null)).outcome().name());
    }

    @ParameterizedTest
    @EnumSource(ActionResult.Warning.class)
    void everyWarningKeepsItsMeaning(ActionResult.Warning warning) {
        this.actions.answer(ActionResult.Outcome.DONE, warning);

        Assertions.assertEquals(Set.of(ActionAnswer.Warning.valueOf(warning.name())), this.actor.act(lift(null)).warnings());
    }

    @Test
    void aLiftNamesTheMuteAndWhoAsked() {
        this.actor.act(lift(JEB));
        this.actor.act(lift(null));

        Assertions.assertEquals(List.of(
                new Asked(NOTCH, 42, null, new ActionOperator("Forum Staff", JEB)),
                new Asked(NOTCH, 42, null, new ActionOperator("Forum Staff", null))), this.actions.asked);
    }

    @Test
    void aChangeSendsOnlyWhatChanges() {
        this.actor.act(change(new Edit("Alt account", null)));
        this.actor.act(change(new Edit(null, new End(END))));
        this.actor.act(change(new Edit(null, new End(null))));
        this.actor.act(change(new Edit("Alt account", new End(END))));

        Assertions.assertEquals(List.of(
                new DeportationChange("Alt account", null),
                new DeportationChange(null, new Release(END)),
                new DeportationChange(null, new Release(null)),
                new DeportationChange("Alt account", new Release(END))),
                this.actions.asked.stream().map(Asked::change).toList());
    }

    @Test
    void noAnswerInTimeIsNotAFailure() {
        this.actions.next = new CompletableFuture<>();

        Assertions.assertEquals(DeportationAnswer.Outcome.NO_ANSWER, this.actor.act(lift(null)).outcome());
    }

    @Test
    void aBrokenAnswerLeavesItOpenWhetherItWasDone() {
        this.actions.next = CompletableFuture.failedFuture(new IllegalStateException("Broken"));

        Assertions.assertEquals(DeportationAnswer.Outcome.NO_ANSWER, this.actor.act(lift(null)).outcome());
    }

    @Test
    void stoppingEndsTheWaitAndKeepsTheInterrupt() {
        this.actions.next = new CompletableFuture<>();
        Thread.currentThread().interrupt();

        Assertions.assertThrows(CancellationException.class, () -> this.actor.act(lift(null)));
        Assertions.assertTrue(Thread.interrupted());
    }

    @Test
    void itKnowsWhoIsDeported() {
        Assertions.assertTrue(this.actor.deported(NOTCH));
        Assertions.assertFalse(this.actor.deported(JEB));
    }

    /** The forum and ActionRules use the number itself, because neither can see Deportation. */
    @Test
    void theLongestReasonIsTheForums() {
        Assertions.assertEquals(173, DeportationActions.MAX_REASON_LENGTH);
    }

    private static ActionRequest lift(@Nullable UUID operator) {
        return new ActionRequest(42, PunishmentType.DEPORTATION, NOTCH, ActionRequest.Kind.LIFT, NOTHING, NOTHING, "Forum Staff", operator);
    }

    private static ActionRequest change(Edit changes) {
        return new ActionRequest(42, PunishmentType.DEPORTATION, NOTCH, ActionRequest.Kind.CHANGE, NOTHING, changes, "Forum Staff", JEB);
    }

    private record Asked(UUID player, long muteId, @Nullable DeportationChange change, ActionOperator operator) {
    }

    private static final class FakeActions implements DeportationActions {

        private final List<Asked> asked = new ArrayList<>();
        private CompletableFuture<ActionResult> next = CompletableFuture.completedFuture(new ActionResult(ActionResult.Outcome.DONE, Set.of()));

        void answer(ActionResult.Outcome outcome, ActionResult.Warning... warnings) {
            this.next = CompletableFuture.completedFuture(new ActionResult(outcome, Set.of(warnings)));
        }

        @Override
        public @NotNull CompletableFuture<ActionResult> lift(@NotNull UUID player, long muteId, @NotNull ActionOperator operator) {
            this.asked.add(new Asked(player, muteId, null, operator));
            return this.next;
        }

        @Override
        public @NotNull CompletableFuture<ActionResult> change(@NotNull UUID player, long muteId, @NotNull DeportationChange change,
                                                               @NotNull ActionOperator operator) {
            this.asked.add(new Asked(player, muteId, change, operator));
            return this.next;
        }
    }

    private static final class Deported implements DeportationApi {

        @Override
        public boolean isDeported(@NotNull UUID player) {
            return player.equals(NOTCH);
        }

        @Override
        public @NotNull Optional<Deportation> deportation(@NotNull UUID player) {
            return Optional.empty();
        }
    }
}
