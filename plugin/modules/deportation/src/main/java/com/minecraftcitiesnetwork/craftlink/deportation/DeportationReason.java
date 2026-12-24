package com.minecraftcitiesnetwork.craftlink.deportation;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jetbrains.annotations.NotNull;

/** The wording Deportation gives the mutes it creates, unchanged since its version 2.0.0. */
final class DeportationReason {

    private static final String PREFIX = "Deportation: ";
    private static final Pattern WORDING =
            Pattern.compile("^Deportation: (.*) \\(Expiry: [^()]*\\)(?: - Completed .*)?$", Pattern.DOTALL);

    private DeportationReason() {
    }

    /** What staff typed, from a deportation mute's reason; empty when it isn't one. */
    static @NotNull Optional<String> parse(@NotNull String muteReason) {
        if (!muteReason.startsWith(PREFIX)) {
            return Optional.empty();
        }
        Matcher wording = WORDING.matcher(muteReason);
        // Staff may have reworded the rest of it.
        return Optional.of(wording.matches() ? wording.group(1) : muteReason.substring(PREFIX.length()));
    }
}
