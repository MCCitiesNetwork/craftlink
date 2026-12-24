package com.minecraftcitiesnetwork.craftlink.punishment;

import com.minecraftcitiesnetwork.craftlink.job.JobOutcome;
import com.minecraftcitiesnetwork.craftlink.punishment.ActionAnswer.Refusal;
import com.minecraftcitiesnetwork.craftlink.punishment.ActionAnswer.Warning;
import java.time.Clock;
import java.util.EnumSet;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * One request about a deportation, which goes through the deportation plugin. The mute itself is only
 * ever ended by {@link #endMute}, and only once the plugin has said that it isn't the current
 * deportation's: otherwise the player could still be deported while the forum shows them as free.
 */
final class DeportationAction {

    private final ActionRequest request;
    private final PunishmentAction mute;
    private final DeportationActor deportations;
    private final PunishmentLabeller labeller;
    private final Clock clock;
    private final Logger logger;

    /** @param mute the same request, for the deportation's mute */
    DeportationAction(@NotNull ActionRequest request, @NotNull PunishmentAction mute, @NotNull DeportationActor deportations,
                      @NotNull PunishmentLabeller labeller, @NotNull Clock clock, @NotNull Logger logger) {
        this.request = request;
        this.mute = mute;
        this.deportations = deportations;
        this.labeller = labeller;
        this.clock = clock;
        this.logger = logger;
    }

    @NotNull JobOutcome carryOut() {
        PunishmentRecord now = this.mute.active().orElse(null);
        // A deportation can outlast its mute, when someone ended that in game.
        if (now == null && !this.labeller.hasOne(this.request.player())) {
            return this.mute.gone();
        }
        return this.request.kind() == ActionRequest.Kind.LIFT ? lift(now) : change(now);
    }

    private @NotNull JobOutcome lift(@Nullable PunishmentRecord now) {
        DeportationAnswer answer = act();
        return switch (answer.outcome()) {
            case DONE -> endMute(now, answer.warnings(), true);
            case NOT_DEPORTED, OTHER_DEPORTATION -> endMute(now, Set.of(), false);
            case MUTE_UNKNOWN -> PunishmentAction.refused(Refusal.MUTE_UNKNOWN, now);
            // The middle two are answers to a change only, so for a lift they mean that it wasn't done.
            case FAILED, MUTE_NOT_ACTIVE, RELEASE_PASSED -> notLifted(now);
            case NO_ANSWER -> JobOutcome.LEFT;
        };
    }

    /**
     * Ends the mute if it still stands: Deportation couldn't, or staff only worded it like a deportation.
     *
     * @param lifted whether the deportation itself was lifted just now
     */
    private @NotNull JobOutcome endMute(@Nullable PunishmentRecord before, @NotNull Set<Warning> warnings, boolean lifted) {
        Set<Warning> left = EnumSet.noneOf(Warning.class);
        left.addAll(warnings);
        left.remove(Warning.MUTE_NOT_ENDED);
        PunishmentRecord now = this.mute.active().orElse(null);
        PunishmentRecord shown = before != null ? before : now;
        PunishmentRecord ended = shown == null ? null : shown.asLifted(null, null, null);
        if (now == null) {
            return lifted ? PunishmentAction.done(ended, left) : this.mute.gone();
        }
        switch (this.mute.end()) {
            case ENDED -> {
                return PunishmentAction.done(ended, left);
            }
            case WAS_OVER -> {
                return lifted ? PunishmentAction.done(ended, left) : this.mute.gone();
            }
            case STILL_ACTIVE -> {
                left.add(Warning.MUTE_NOT_ENDED);
                return lifted ? PunishmentAction.done(now, left) : PunishmentAction.refused(Refusal.FAILED, now);
            }
            default -> {
                return JobOutcome.LEFT;
            }
        }
    }

    /** Reads the state again, and leaves the mute alone whatever it finds. */
    private @NotNull JobOutcome notLifted(@Nullable PunishmentRecord before) {
        PunishmentRecord now = this.mute.active().orElse(null);
        if (now == null && !this.labeller.hasOne(this.request.player())) {
            return this.mute.gone();
        }
        return PunishmentAction.refused(Refusal.FAILED, now != null ? now : before);
    }

    private @NotNull JobOutcome change(@Nullable PunishmentRecord now) {
        if (!ActionRules.valid(this.request.changes(), PunishmentType.DEPORTATION, this.clock.instant())) {
            return PunishmentAction.refused(Refusal.INVALID, now);
        }
        if (now != null && !ActionRules.asExpected(now, this.request)) {
            return PunishmentAction.refused(Refusal.CHANGED_SINCE, now);
        }
        // Sent on even when it has the new values already, so Deportation can repair a mute left with the old text.
        DeportationAnswer answer = act();
        return switch (answer.outcome()) {
            case DONE -> PunishmentAction.done(now == null ? null : changed(latest(now)), answer.warnings());
            case NOT_DEPORTED, OTHER_DEPORTATION -> PunishmentAction.refused(Refusal.NOT_DEPORTED, now);
            case MUTE_UNKNOWN -> PunishmentAction.refused(Refusal.MUTE_UNKNOWN, now);
            case MUTE_NOT_ACTIVE -> PunishmentAction.refused(Refusal.MUTE_NOT_ACTIVE, now);
            case RELEASE_PASSED -> PunishmentAction.refused(Refusal.INVALID, now);
            case FAILED -> notChanged();
            case NO_ANSWER -> JobOutcome.LEFT;
        };
    }

    private @NotNull JobOutcome notChanged() {
        PunishmentRecord now = this.mute.active().orElse(null);
        return now != null && ActionRules.has(now, this.request.changes()) ? PunishmentAction.done(now, Set.of())
                : PunishmentAction.refused(Refusal.FAILED, now);
    }

    /** Read again, because another server's change can reach this one only now. The answer stands without it. */
    private @NotNull PunishmentRecord latest(@NotNull PunishmentRecord before) {
        try {
            return this.mute.active().orElse(before);
        } catch (PunishmentSource.Unavailable unread) {
            return before;
        }
    }

    private @NotNull PunishmentRecord changed(@NotNull PunishmentRecord before) {
        Edit changes = this.request.changes();
        return before.asDeportation(changes.reason() == null ? before.reason() : changes.reason(),
                changes.end() == null ? before.endsAt() : changes.end().at());
    }

    /** Anything that goes wrong counts as no answer, because the deportation may have been changed all the same. */
    private @NotNull DeportationAnswer act() {
        try {
            return this.deportations.act(this.request);
        } catch (CancellationException stopping) {
            throw stopping;
        } catch (RuntimeException | LinkageError unexpected) {
            this.logger.log(Level.WARNING, "Deportation went wrong while carrying out a staff action from the forum. "
                    + "It is tried again when the forum hands it out again.", unexpected);
            return new DeportationAnswer(DeportationAnswer.Outcome.NO_ANSWER, Set.of());
        }
    }
}
