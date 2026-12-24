package com.minecraftcitiesnetwork.craftlink.punishment;

import java.util.Set;
import org.jetbrains.annotations.NotNull;

/**
 * How the deportation plugin answered a request.
 *
 * @param warnings what was left over after it was done
 */
public record DeportationAnswer(@NotNull Outcome outcome, @NotNull Set<ActionAnswer.Warning> warnings) {

    public DeportationAnswer {
        warnings = Set.copyOf(warnings);
    }

    /** What happened to the deportation. */
    public enum Outcome {
        DONE, NOT_DEPORTED,
        /** The player's deportation now is another one, with a mute of its own. */
        OTHER_DEPORTATION,
        /** The player is deported, but no mute is stored for it, so this one may be its own. */
        MUTE_UNKNOWN,
        MUTE_NOT_ACTIVE,
        /** The new end isn't in the future. */
        RELEASE_PASSED,
        /** Not done, or not confirmed. */
        FAILED,
        /** Nothing came in time, so it may still happen. */
        NO_ANSWER
    }
}
