package com.minecraftcitiesnetwork.craftlink.punishment;

import java.util.Locale;
import java.util.Set;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The final answer to a staff action.
 *
 * @param refusal why it was refused; null for any other code
 * @param warnings what was left over after it was done
 * @param now the punishment as it is now, or null when it is gone or couldn't be read
 */
public record ActionAnswer(@NotNull Code code, @Nullable Refusal refusal, @NotNull Set<Warning> warnings,
                           @Nullable PunishmentRecord now) {

    public ActionAnswer {
        warnings = Set.copyOf(warnings);
    }

    /** How it went. */
    public enum Code {
        DONE, ALREADY_LIFTED, REFUSED;

        /** The code's name in the API. */
        public @NotNull String wireName() {
            return ActionAnswer.wireName(this);
        }
    }

    /** Why nothing was done. */
    public enum Refusal {
        EXPIRED, NOT_FOUND,
        /** It has neither the value staff saw nor the new one. */
        CHANGED_SINCE,
        /** The mute belongs to a deportation, so it can't be acted on as a mute. */
        IS_DEPORTATION,
        NOT_DEPORTED, MUTE_NOT_ACTIVE,
        /** The player is deported, but it isn't known with which mute. */
        MUTE_UNKNOWN,
        INVALID, FAILED;

        /** The reason's name in the API. */
        public @NotNull String wireName() {
            return ActionAnswer.wireName(this);
        }
    }

    /** What was left over. */
    public enum Warning {
        MUTE_NOT_ENDED, MUTE_NOT_UPDATED, GROUP_NOT_REMOVED, OTHER;

        /** The warning's name in the API. */
        public @NotNull String wireName() {
            return ActionAnswer.wireName(this);
        }
    }

    private static @NotNull String wireName(@NotNull Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
