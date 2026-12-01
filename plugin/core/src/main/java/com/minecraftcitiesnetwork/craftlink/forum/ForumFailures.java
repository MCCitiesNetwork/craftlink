package com.minecraftcitiesnetwork.craftlink.forum;

import java.util.concurrent.CompletionException;
import org.jetbrains.annotations.NotNull;

/** Unwraps what a future failed with. */
public final class ForumFailures {

    private ForumFailures() {
    }

    /** The real cause, without the {@link CompletionException} a chained future wraps it in. */
    public static @NotNull Throwable cause(@NotNull Throwable failure) {
        return failure instanceof CompletionException && failure.getCause() != null ? failure.getCause() : failure;
    }

    /**
     * Whether the failure is about the connection (the forum is down, erroring, or refusing the key),
     * rather than about one request the forum turned down. Only connection failures are worth retrying.
     */
    public static boolean isConnectionFailure(@NotNull Throwable failure) {
        return cause(failure) instanceof ForumException forumException
                && forumException.kind() != ForumException.Kind.BAD_RESPONSE;
    }

    /** The failure as a {@link ForumException}; anything else counts as a bad response. */
    public static @NotNull ForumException unwrap(@NotNull Throwable failure) {
        Throwable cause = cause(failure);
        if (cause instanceof ForumException forumException) {
            return forumException;
        }
        return new ForumException(ForumException.Kind.BAD_RESPONSE, cause.toString(), cause);
    }
}
