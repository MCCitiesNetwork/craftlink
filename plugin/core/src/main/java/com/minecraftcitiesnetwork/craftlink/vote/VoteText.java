package com.minecraftcitiesnetwork.craftlink.vote;

import java.util.Optional;
import java.util.regex.Pattern;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** What CraftLink accepts of the two texts in a vote, which anyone can type or send. */
final class VoteText {

    static final int MAX_SITE_LENGTH = 100;
    // A Minecraft name, with the prefix Floodgate gives Bedrock players.
    private static final Pattern NAME = Pattern.compile("[.*-]?[A-Za-z0-9_]{1,16}");

    private VoteText() {
    }

    /** The name without spaces around it, or empty when no player can have it. */
    static @NotNull Optional<String> name(@Nullable String typed) {
        return Optional.ofNullable(typed).map(String::trim).filter(name -> NAME.matcher(name).matches());
    }

    /** The site without spaces around it, cut to {@link #MAX_SITE_LENGTH}, or empty when it is blank. */
    static @NotNull Optional<String> site(@Nullable String sent) {
        return Optional.ofNullable(sent).map(String::trim).map(VoteText::cut).filter(site -> !site.isBlank());
    }

    private static @NotNull String cut(@NotNull String site) {
        if (site.length() <= MAX_SITE_LENGTH) {
            return site;
        }
        // Half of a character outside the basic plane isn't text.
        boolean splits = Character.isHighSurrogate(site.charAt(MAX_SITE_LENGTH - 1));
        return site.substring(0, splits ? MAX_SITE_LENGTH - 1 : MAX_SITE_LENGTH).trim();
    }
}
