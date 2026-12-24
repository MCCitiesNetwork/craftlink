package com.minecraftcitiesnetwork.craftlink.punishment;

import java.util.Locale;
import org.jetbrains.annotations.NotNull;

/** What kind of punishment it is. A kick is over as soon as it is given. */
public enum PunishmentType {
    BAN, MUTE, WARN, KICK, DEPORTATION;

    /** The type's name in the API. */
    public @NotNull String wireName() {
        return name().toLowerCase(Locale.ROOT);
    }
}
