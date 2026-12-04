package com.minecraftcitiesnetwork.craftlink.forum;

import com.minecraftcitiesnetwork.craftlink.Outage;
import org.jetbrains.annotations.NotNull;

/** A request to the forum that did not succeed, and which kind of failure it was. */
public final class ForumException extends RuntimeException {

    /** What went wrong, which decides how the plugin reacts. */
    public enum Kind {
        /** The forum could not be reached at all. */
        UNREACHABLE,
        /** The forum refused the API key, or the key lacks the craftlink:server scope. */
        KEY_REJECTED,
        /** The forum answered with a server error. */
        SERVER_ERROR,
        /**
         * The forum's reply isn't one this plugin can use: malformed, or an error it has no handling
         * for, such as turning one request down. About that request, not the connection.
         */
        BAD_RESPONSE
    }

    private final Kind kind;

    public ForumException(@NotNull Kind kind, @NotNull String message) {
        super(message);
        this.kind = kind;
    }

    public ForumException(@NotNull Kind kind, @NotNull String message, @NotNull Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public @NotNull Kind kind() {
        return this.kind;
    }

    /**
     * Whether a failure is an outage, nobody's fault in particular and worth retrying for everyone: a
     * forum failure about the connection rather than one request, or any other {@link Outage}. Both
     * are runtime exceptions.
     */
    public static boolean isOutage(@NotNull Throwable failure) {
        return failure instanceof Outage
                || failure instanceof ForumException forum && forum.kind() != Kind.BAD_RESPONSE;
    }
}
