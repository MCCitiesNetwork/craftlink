package com.minecraftcitiesnetwork.craftlink.libertybans;

import com.minecraftcitiesnetwork.craftlink.punishment.Edit;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentActor;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentRecord;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentSource;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentType;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import space.arim.libertybans.api.LibertyBans;
import space.arim.libertybans.api.punish.EnforcementOptions;
import space.arim.libertybans.api.punish.EnforcementOptions.Broadcasting;
import space.arim.libertybans.api.punish.EnforcementOptions.Enforcement;
import space.arim.libertybans.api.punish.EnforcementOptionsFactory;
import space.arim.libertybans.api.punish.Punishment;
import space.arim.libertybans.api.punish.PunishmentEditor;
import space.arim.libertybans.api.punish.RevocationOrder;
import space.arim.omnibus.util.concurrent.ReactionStage;

/**
 * Lifts and changes LibertyBans' punishments. LibertyBans saves first and then tells the servers, and an
 * answer fails when either does. So after a failure this reads again, and when the change was saved
 * it tells the servers once more.
 */
final class LibertyBansActor implements PunishmentActor {

    private static final Duration ANSWER_LIMIT = Duration.ofSeconds(5);

    private final LibertyBans libertyBans;
    private final Duration answerLimit;

    LibertyBansActor(@NotNull LibertyBans libertyBans) {
        this(libertyBans, ANSWER_LIMIT);
    }

    /** For tests, which can't wait as long. */
    LibertyBansActor(@NotNull LibertyBans libertyBans, @NotNull Duration answerLimit) {
        this.libertyBans = libertyBans;
        this.answerLimit = answerLimit;
    }

    @Override
    public @NotNull Optional<PunishmentRecord> active(long id, @NotNull PunishmentType type) {
        return new LibertyBansAnswers(this.answerLimit).await(LibertyBansAnswers.ask(
                () -> this.libertyBans.getSelector().getActivePunishmentByIdAndType(id, type(type))))
                .flatMap(LibertyBansRecords::toRecord);
    }

    @Override
    public boolean lift(long id, @NotNull PunishmentType type) {
        LibertyBansAnswers answers = new LibertyBansAnswers(this.answerLimit);
        // Not revokeById, which fails for a punishment that is no longer active.
        RevocationOrder order = this.libertyBans.getRevoker().revokeByIdAndType(id, type(type));
        try {
            if (answers.await(LibertyBansAnswers.ask(() -> order.undoPunishment(everywhereQuietly(order))))) {
                return true;
            }
        } catch (PunishmentSource.Unavailable failed) {
            if (tooLate(failed) || stands(id, answers).isPresent()) {
                throw failed;
            }
            unenforce(id, answers);
            return true;
        }
        // Perhaps lifted by an earlier try that this server didn't hear of in full.
        unenforce(id, answers);
        return false;
    }

    @Override
    public @NotNull Optional<PunishmentRecord> change(long id, @NotNull Edit changes) {
        LibertyBansAnswers answers = new LibertyBansAnswers(this.answerLimit);
        // Read right before, because LibertyBans also changes a lifted punishment, and then enforces it again.
        Punishment punishment = stands(id, answers).orElse(null);
        if (punishment == null) {
            return Optional.empty();
        }
        try {
            return answers.await(LibertyBansAnswers.ask(() -> punishment.modifyPunishment(editor -> edit(editor, changes))))
                    .flatMap(LibertyBansRecords::toRecord);
        } catch (PunishmentSource.Unavailable failed) {
            Punishment now = tooLate(failed) ? null : stands(id, answers).orElse(null);
            if (now == null || !has(now, changes)) {
                throw failed;
            }
            tellServers(now, now::enforcePunishment, answers);
            return LibertyBansRecords.toRecord(now);
        }
    }

    private static void edit(@NotNull PunishmentEditor editor, @NotNull Edit changes) {
        if (changes.reason() != null) {
            editor.setReason(changes.reason());
        }
        if (changes.end() != null) {
            editor.setEndDate(end(changes.end().at()));
        }
    }

    private static boolean has(@NotNull Punishment punishment, @NotNull Edit changes) {
        return (changes.reason() == null || changes.reason().equals(punishment.getReason()))
                && (changes.end() == null || end(changes.end().at()).getEpochSecond() == punishment.getEndDate().getEpochSecond());
    }

    private static @NotNull Instant end(@Nullable Instant at) {
        return at == null ? Punishment.PERMANENT_END_DATE : at;
    }

    private @NotNull Optional<Punishment> stands(long id, @NotNull LibertyBansAnswers answers) {
        return answers.await(LibertyBansAnswers.ask(() -> this.libertyBans.getSelector().getActivePunishmentById(id)));
    }

    /** Makes sure the servers know that a punishment is over. */
    private void unenforce(long id, @NotNull LibertyBansAnswers answers) {
        try {
            if (stands(id, answers).isEmpty()) {
                answers.await(LibertyBansAnswers.ask(() -> this.libertyBans.getSelector().getHistoricalPunishmentById(id)))
                        .ifPresent(punishment -> tellServers(punishment, punishment::unenforcePunishment, answers));
            }
        } catch (PunishmentSource.Unavailable ignored) {
            // Whether it was lifted is known by now, and LibertyBans' own sync catches up.
        }
    }

    /** One more try at what already went wrong once. It is saved either way, and LibertyBans' own sync catches up. */
    private static void tellServers(@NotNull Punishment punishment, @NotNull Function<EnforcementOptions, ReactionStage<?>> how,
                                    @NotNull LibertyBansAnswers answers) {
        try {
            answers.await(LibertyBansAnswers.ask(() -> how.apply(everywhereQuietly(punishment)).thenApply(ignored -> true)));
        } catch (PunishmentSource.Unavailable ignored) {
            // Left to LibertyBans.
        }
    }

    /** On every server, without LibertyBans' notice to staff, which would show a placeholder instead of a name. */
    private static @NotNull EnforcementOptions everywhereQuietly(@NotNull EnforcementOptionsFactory factory) {
        return factory.enforcementOptionsBuilder().enforcement(Enforcement.GLOBAL).broadcasting(Broadcasting.NONE).build();
    }

    private static boolean tooLate(@NotNull PunishmentSource.Unavailable failed) {
        return failed.getCause() instanceof TimeoutException;
    }

    private static space.arim.libertybans.api.@NotNull PunishmentType type(@NotNull PunishmentType type) {
        return switch (type) {
            case BAN -> space.arim.libertybans.api.PunishmentType.BAN;
            // LibertyBans has a deportation as a mute.
            case MUTE, DEPORTATION -> space.arim.libertybans.api.PunishmentType.MUTE;
            case WARN -> space.arim.libertybans.api.PunishmentType.WARN;
            case KICK -> space.arim.libertybans.api.PunishmentType.KICK;
        };
    }
}
