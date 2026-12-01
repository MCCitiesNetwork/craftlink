package com.minecraftcitiesnetwork.craftlink.forum;

import java.util.concurrent.CompletionException;
import org.jetbrains.annotations.NotNull;

/** Turns whatever a forum future failed with into a {@link ForumException}. */
public final class ForumFailures {

    private ForumFailures() {
    }

    public static @NotNull ForumException unwrap(@NotNull Throwable failure) {
        Throwable cause = failure instanceof CompletionException && failure.getCause() != null ? failure.getCause() : failure;
        if (cause instanceof ForumException forumException) {
            return forumException;
        }
        return new ForumException(ForumException.Kind.BAD_RESPONSE, cause.toString(), cause);
    }
}
