package com.minecraftcitiesnetwork.craftlink;

import org.jetbrains.annotations.NotNull;

/**
 * Something CraftLink relies on can't be used right now, such as the permission plugin's storage. It
 * is nobody's fault in particular: a job that meets it isn't failed, and the sync cycle starts no more
 * jobs. A forum outage is a {@code ForumException} instead; {@code ForumException.isOutage} covers both.
 */
public abstract class Outage extends RuntimeException {

    protected Outage(@NotNull String message, @NotNull Throwable cause) {
        super(message, cause);
    }
}
