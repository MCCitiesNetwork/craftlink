package com.minecraftcitiesnetwork.craftlink.punishment;

import com.minecraftcitiesnetwork.craftlink.job.JobOutcome;
import com.minecraftcitiesnetwork.craftlink.punishment.ActionAnswer.Code;
import com.minecraftcitiesnetwork.craftlink.punishment.ActionAnswer.Refusal;
import com.minecraftcitiesnetwork.craftlink.punishment.ActionAnswer.Warning;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * One request, carried out on the source's own punishment. It works from the punishment as it is now,
 * not as staff saw it. Any call here throws {@link PunishmentSource.Unavailable} when the source
 * doesn't answer, which leaves the job.
 */
final class PunishmentAction {

    private final ActionRequest request;
    private final PunishmentSource source;
    private final PunishmentActor actor;
    private final @Nullable PunishmentLabeller labeller;
    private final @Nullable DeportationActor deportations;
    private final Clock clock;

    PunishmentAction(@NotNull ActionRequest request, @NotNull PunishmentSource source, @NotNull PunishmentActor actor,
                     @Nullable PunishmentLabeller labeller, @Nullable DeportationActor deportations, @NotNull Clock clock) {
        this.request = request;
        this.source = source;
        this.actor = actor;
        this.labeller = labeller;
        this.deportations = deportations;
        this.clock = clock;
    }

    @NotNull JobOutcome carryOut() {
        if (this.request.type() == PunishmentType.KICK) {
            return refused(Refusal.INVALID, null);
        }
        PunishmentRecord now = active().orElse(null);
        if (now == null) {
            JobOutcome gone = gone();
            refreshOwnCopy(gone);
            return gone;
        }
        if (this.request.type() == PunishmentType.MUTE && isDeportation(now)) {
            return refused(Refusal.IS_DEPORTATION, now);
        }
        return this.request.kind() == ActionRequest.Kind.LIFT ? lift(now) : change(now);
    }

    private @NotNull JobOutcome lift(@NotNull PunishmentRecord now) {
        return switch (end()) {
            case ENDED -> done(now.asLifted(null, null, null), Set.of());
            case WAS_OVER -> gone();
            case STILL_ACTIVE -> refused(Refusal.FAILED, now);
            case UNCLEAR -> JobOutcome.LEFT;
        };
    }

    /**
     * Ends the punishment in the source. When the answer doesn't come, reading again tells whether it
     * worked. If the punishment still stands then, the call may yet land, so that isn't called failed.
     */
    @NotNull Ending end() {
        boolean lifted;
        try {
            lifted = this.actor.lift(this.request.id(), sourceType());
        } catch (CancellationException stopping) {
            throw stopping;
        } catch (RuntimeException unclear) {
            return active().isEmpty() ? Ending.ENDED : Ending.UNCLEAR;
        }
        if (lifted) {
            return Ending.ENDED;
        }
        return active().isEmpty() ? Ending.WAS_OVER : Ending.STILL_ACTIVE;
    }

    private @NotNull JobOutcome change(@NotNull PunishmentRecord now) {
        if (!ActionRules.valid(this.request.changes(), this.request.type(), this.clock.instant())) {
            return refused(Refusal.INVALID, now);
        }
        if (!ActionRules.asExpected(now, this.request)) {
            return refused(Refusal.CHANGED_SINCE, now);
        }
        if (ActionRules.has(now, this.request.changes())) {
            return done(now, Set.of());
        }
        try {
            Optional<PunishmentRecord> changed = this.actor.change(this.request.id(), this.request.changes());
            return changed.isPresent() ? done(changed.get(), Set.of()) : gone();
        } catch (CancellationException stopping) {
            throw stopping;
        } catch (RuntimeException unclear) {
            PunishmentRecord after = active().orElse(null);
            if (after == null) {
                return gone();
            }
            return ActionRules.has(after, this.request.changes()) ? done(after, Set.of()) : JobOutcome.LEFT;
        }
    }

    /** The punishment, labelled, while it is in force and is this player's. */
    @NotNull Optional<PunishmentRecord> active() {
        return this.actor.active(this.request.id(), sourceType()).filter(this::isTheOne).map(record -> labelled(record, true));
    }

    /** The answer for a punishment that isn't in force any more, or never was. */
    @NotNull JobOutcome gone() {
        PunishmentRecord found = this.source.find(List.of(this.request.id())).get(this.request.id());
        if (found == null || !isTheOne(found)) {
            return refused(Refusal.NOT_FOUND, null);
        }
        PunishmentRecord past = labelled(found, false);
        if (past.endsAt() != null && !past.endsAt().isAfter(this.clock.instant())) {
            return refused(Refusal.EXPIRED, past);
        }
        return new JobOutcome.Answered(new ActionAnswer(Code.ALREADY_LIFTED, null, Set.of(), past.asLifted(null, null, null)));
    }

    /**
     * A mute may have been ended by an earlier try whose answer was lost, on a server that didn't hear
     * of it in full. Lifting it once more changes nothing but this server's own copy.
     */
    private void refreshOwnCopy(@NotNull JobOutcome gone) {
        if (this.request.type() != PunishmentType.MUTE || this.request.kind() != ActionRequest.Kind.LIFT
                || !(gone instanceof JobOutcome.Answered answered) || answered.answer().code() != Code.ALREADY_LIFTED
                || answered.answer().now() == null || isDeportation(answered.answer().now())) {
            return;
        }
        try {
            this.actor.lift(this.request.id(), PunishmentType.MUTE);
        } catch (CancellationException stopping) {
            throw stopping;
        } catch (RuntimeException ignored) {
            // The answer stands. LibertyBans' own sync catches up.
        }
    }

    /**
     * Ending a deportation's mute alone would leave the player deported while the forum shows them free.
     * A player has only one mute of their own at a time, so while they are deported it is that one.
     */
    private boolean isDeportation(@NotNull PunishmentRecord mute) {
        return mute.type() == PunishmentType.DEPORTATION || mute.reason().startsWith(ActionRules.DEPORTATION_WORDING)
                || this.deportations != null && mute.playerOnly() && this.deportations.deported(mute.player());
    }

    private boolean isTheOne(@NotNull PunishmentRecord record) {
        return record.player().equals(this.request.player()) && record.type() == sourceType();
    }

    /** The source has a deportation as a mute. */
    private @NotNull PunishmentType sourceType() {
        return this.request.type() == PunishmentType.DEPORTATION ? PunishmentType.MUTE : this.request.type();
    }

    private @NotNull PunishmentRecord labelled(@NotNull PunishmentRecord record, boolean active) {
        return this.labeller == null ? record : this.labeller.label(record, active);
    }

    static @NotNull JobOutcome done(@Nullable PunishmentRecord now, @NotNull Set<Warning> warnings) {
        return new JobOutcome.Answered(new ActionAnswer(Code.DONE, null, warnings, now));
    }

    static @NotNull JobOutcome refused(@NotNull Refusal refusal, @Nullable PunishmentRecord now) {
        return new JobOutcome.Answered(new ActionAnswer(Code.REFUSED, refusal, Set.of(), now));
    }

    /** How ending a punishment went. */
    enum Ending {
        /** This request ended it. */
        ENDED,
        /** It was over already. */
        WAS_OVER,
        /** The source said no, and it still stands. */
        STILL_ACTIVE,
        /** No answer came, and it still stands for now. */
        UNCLEAR
    }
}
