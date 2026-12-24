package com.minecraftcitiesnetwork.craftlink.deportation;

import com.minecraftcitiesnetwork.craftlink.punishment.ActionAnswer;
import com.minecraftcitiesnetwork.craftlink.punishment.ActionRequest;
import com.minecraftcitiesnetwork.craftlink.punishment.DeportationActor;
import com.minecraftcitiesnetwork.craftlink.punishment.DeportationAnswer;
import com.minecraftcitiesnetwork.craftlink.punishment.Edit;
import com.minecraftcitiesnetwork.deportation.api.ActionOperator;
import com.minecraftcitiesnetwork.deportation.api.ActionResult;
import com.minecraftcitiesnetwork.deportation.api.DeportationActions;
import com.minecraftcitiesnetwork.deportation.api.DeportationApi;
import com.minecraftcitiesnetwork.deportation.api.DeportationChange;
import com.minecraftcitiesnetwork.deportation.api.Release;
import java.time.Duration;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.bukkit.plugin.ServicesManager;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Lifts and changes deportations through Deportation. Its types for that are new in 2.3.0, so only this class names them. */
final class DeportationActionsActor implements DeportationActor {

    private static final Duration ANSWER_LIMIT = Duration.ofSeconds(15);

    private final DeportationActions actions;
    private final DeportationApi deportations;
    private final Duration answerLimit;

    /** @param answerLimit how long to wait for Deportation */
    DeportationActionsActor(@NotNull DeportationActions actions, @NotNull DeportationApi deportations,
                            @NotNull Duration answerLimit) {
        this.actions = actions;
        this.deportations = deportations;
        this.answerLimit = answerLimit;
    }

    /**
     * Null when Deportation doesn't offer its actions.
     *
     * @throws LinkageError when Deportation is older than 2.3.0
     */
    static @Nullable DeportationActor find(@NotNull ServicesManager services, @NotNull DeportationApi deportations) {
        DeportationActions actions = services.load(DeportationActions.class);
        return actions == null ? null : new DeportationActionsActor(actions, deportations, ANSWER_LIMIT);
    }

    @Override
    public @NotNull DeportationAnswer act(@NotNull ActionRequest request) {
        try {
            ActionResult result = ask(request).get(this.answerLimit.toMillis(), TimeUnit.MILLISECONDS);
            return new DeportationAnswer(outcome(result.outcome()), warnings(result.warnings()));
        } catch (TimeoutException | ExecutionException ignored) {
            // Neither tells whether it was done.
            return new DeportationAnswer(DeportationAnswer.Outcome.NO_ANSWER, Set.of());
        } catch (InterruptedException stopping) {
            Thread.currentThread().interrupt();
            throw new CancellationException("CraftLink is stopping");
        }
    }

    @Override
    public boolean deported(@NotNull UUID player) {
        return this.deportations.isDeported(player);
    }

    private @NotNull CompletableFuture<ActionResult> ask(@NotNull ActionRequest request) {
        ActionOperator operator = new ActionOperator(request.operatorName(), request.operator());
        return switch (request.kind()) {
            case LIFT -> this.actions.lift(request.player(), request.id(), operator);
            case CHANGE -> this.actions.change(request.player(), request.id(), change(request.changes()), operator);
        };
    }

    private static @NotNull DeportationChange change(@NotNull Edit changes) {
        return new DeportationChange(changes.reason(), changes.end() == null ? null : new Release(changes.end().at()));
    }

    // The defaults below are for values that a later Deportation adds.

    private static DeportationAnswer.@NotNull Outcome outcome(ActionResult.@NotNull Outcome outcome) {
        return switch (outcome) {
            case DONE -> DeportationAnswer.Outcome.DONE;
            case NOT_DEPORTED -> DeportationAnswer.Outcome.NOT_DEPORTED;
            case OTHER_DEPORTATION -> DeportationAnswer.Outcome.OTHER_DEPORTATION;
            case MUTE_UNKNOWN -> DeportationAnswer.Outcome.MUTE_UNKNOWN;
            case MUTE_NOT_ACTIVE -> DeportationAnswer.Outcome.MUTE_NOT_ACTIVE;
            case RELEASE_PASSED -> DeportationAnswer.Outcome.RELEASE_PASSED;
            default -> DeportationAnswer.Outcome.FAILED;
        };
    }

    private static @NotNull Set<ActionAnswer.Warning> warnings(@NotNull Set<ActionResult.Warning> warnings) {
        Set<ActionAnswer.Warning> found = EnumSet.noneOf(ActionAnswer.Warning.class);
        for (ActionResult.Warning warning : warnings) {
            found.add(switch (warning) {
                case MUTE_NOT_ENDED -> ActionAnswer.Warning.MUTE_NOT_ENDED;
                case GROUP_NOT_REMOVED -> ActionAnswer.Warning.GROUP_NOT_REMOVED;
                case MUTE_NOT_UPDATED -> ActionAnswer.Warning.MUTE_NOT_UPDATED;
                default -> ActionAnswer.Warning.OTHER;
            });
        }
        return found;
    }
}
