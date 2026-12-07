package com.minecraftcitiesnetwork.craftlink.forum;

import com.minecraftcitiesnetwork.craftlink.Outage;
import java.time.Duration;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** A request to the forum that did not succeed, and which kind of failure it was. */
public final class ForumException extends RuntimeException {

    /** What went wrong, which decides how the plugin reacts. */
    public enum Kind {
        /** The forum could not be reached at all, or a proxy in front of it answered 502, 503 or 504. */
        UNREACHABLE,
        /** The forum refused the API key, or the key lacks the craftlink:server scope. */
        KEY_REJECTED,
        /**
         * The forum answered with a server error. It may be about the whole forum or only the one
         * record the request was about, so work about one job or player counts it against that item.
         */
        SERVER_ERROR,
        /**
         * The forum's reply isn't one this plugin can use: malformed, or an error it has no handling
         * for, such as turning one request down. About that request, not the connection.
         */
        BAD_RESPONSE
    }

    private final Kind kind;
    private final @Nullable Duration retryAfter;

    public ForumException(@NotNull Kind kind, @NotNull String message) {
        this(kind, message, (Duration) null);
    }

    /** @param retryAfter how long the forum, or a proxy in front of it, asked to be left alone, if it said */
    public ForumException(@NotNull Kind kind, @NotNull String message, @Nullable Duration retryAfter) {
        super(message);
        this.kind = kind;
        this.retryAfter = retryAfter;
    }

    public ForumException(@NotNull Kind kind, @NotNull String message, @NotNull Throwable cause) {
        super(message, cause);
        this.kind = kind;
        this.retryAfter = null;
    }

    public @NotNull Kind kind() {
        return this.kind;
    }

    /** How long the forum asked to be left alone (a Retry-After header in seconds), or null when it didn't say. */
    public @Nullable Duration retryAfter() {
        return this.retryAfter;
    }

    /**
     * Whether a failure met while working on one job or player is an outage, nobody's fault in
     * particular and worth retrying for everyone: the forum can't be reached or refuses the key, or
     * any other {@link Outage}. A server error is not one, since it may come from that one record.
     * Both kinds are runtime exceptions.
     */
    public static boolean isOutage(@NotNull Throwable failure) {
        return failure instanceof Outage || failure instanceof ForumException forum
                && (forum.kind() == Kind.UNREACHABLE || forum.kind() == Kind.KEY_REJECTED);
    }
}
