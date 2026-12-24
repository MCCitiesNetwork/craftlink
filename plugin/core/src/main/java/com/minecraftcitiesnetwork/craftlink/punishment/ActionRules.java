package com.minecraftcitiesnetwork.craftlink.punishment;

import java.time.Instant;
import java.util.regex.Pattern;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** What a changed reason or end may be, and when a punishment already has it. */
final class ActionRules {

    /** How a deportation's mute starts. A mute worded like this is taken for a deportation for good. */
    static final String DEPORTATION_WORDING = "Deportation: ";

    private static final int MAX_REASON = 256;
    // In Java characters, as Deportation counts them: it adds its own text to the mute, up to LibertyBans' limit.
    private static final int MAX_DEPORTATION_REASON = 173;
    private static final int DEPORTATION_END_TOLERANCE_SECONDS = 5;
    private static final Pattern LINE_BREAK = Pattern.compile("\\R");
    // LibertyBans would fill these in when it shows the punishment.
    private static final Pattern VARIABLE = Pattern.compile("%[A-Z0-9_]+%");

    private ActionRules() {
    }

    /** Whether the changes may be made. The forum checks the same, but this server is the one that writes them. */
    static boolean valid(@NotNull Edit changes, @NotNull PunishmentType type, @NotNull Instant now) {
        return (changes.reason() == null || validReason(changes.reason(), type))
                && (changes.end() == null || changes.end().at() == null || changes.end().at().isAfter(now));
    }

    private static boolean validReason(@NotNull String reason, @NotNull PunishmentType type) {
        boolean fits = type == PunishmentType.DEPORTATION ? reason.length() <= MAX_DEPORTATION_REASON
                : reason.codePointCount(0, reason.length()) <= MAX_REASON;
        return fits && !reason.isBlank() && !LINE_BREAK.matcher(reason).find() && !VARIABLE.matcher(reason).find()
                && !(type == PunishmentType.MUTE && reason.startsWith(DEPORTATION_WORDING));
    }

    /** Whether the punishment has every one of these values. */
    static boolean has(@NotNull PunishmentRecord record, @NotNull Edit values) {
        return (values.reason() == null || sameReason(record, values.reason()))
                && (values.end() == null || sameEnd(record, values.end().at()));
    }

    /** Whether each part that changes still has the value staff saw, or has the new one already. */
    static boolean asExpected(@NotNull PunishmentRecord record, @NotNull ActionRequest request) {
        Edit expected = request.expected();
        Edit changes = request.changes();
        return (changes.reason() == null || sameReason(record, changes.reason())
                || expected.reason() != null && sameReason(record, expected.reason()))
                && (changes.end() == null || sameEnd(record, changes.end().at())
                || expected.end() != null && sameEnd(record, expected.end().at()));
    }

    /**
     * A server that knows a deportation only from its mute may see the reason shortened, while the
     * forum has it whole, or the other way round.
     */
    private static boolean sameReason(@NotNull PunishmentRecord record, @NotNull String reason) {
        String now = record.reason();
        return now.equals(reason) || record.type() == PunishmentType.DEPORTATION
                && (now.equals(shortened(reason)) || shortened(now).equals(reason));
    }

    /** The reason as Deportation words it in the mute: one that is too long ends in an ellipsis, with no character split. */
    private static @NotNull String shortened(@NotNull String reason) {
        if (reason.length() <= MAX_DEPORTATION_REASON) {
            return reason;
        }
        int kept = MAX_DEPORTATION_REASON - 1;
        return reason.substring(0, Character.isHighSurrogate(reason.charAt(kept - 1)) ? kept - 1 : kept) + "…";
    }

    /** In whole seconds, as the API has them. A deportation and its mute each work out the end, moments apart. */
    private static boolean sameEnd(@NotNull PunishmentRecord record, @Nullable Instant end) {
        Instant now = record.endsAt();
        if (now == null || end == null) {
            return now == end;
        }
        long apart = Math.abs(now.getEpochSecond() - end.getEpochSecond());
        return apart <= (record.type() == PunishmentType.DEPORTATION ? DEPORTATION_END_TOLERANCE_SECONDS : 0);
    }
}
