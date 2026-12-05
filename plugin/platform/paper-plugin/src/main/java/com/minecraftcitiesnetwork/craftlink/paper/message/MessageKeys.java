package com.minecraftcitiesnetwork.craftlink.paper.message;

/** Every key in messages.yml. MessageKeysTest checks the two match in both directions. */
public final class MessageKeys {

    public static final String LINK_OPEN = "link.open";
    public static final String LINK_ALREADY_LINKED = "link.already-linked";
    public static final String LINK_UNAVAILABLE = "link.unavailable";
    public static final String LINK_FORUM_UNREACHABLE = "link.forum-unreachable";
    public static final String LINK_PLAYERS_ONLY = "link.players-only";
    public static final String LINK_LINKED = "link.linked";

    public static final String STATUS_CONNECTED = "status.connected";
    public static final String STATUS_NOT_CONNECTED = "status.not-connected";
    public static final String STATUS_KEY_REJECTED = "status.key-rejected";
    public static final String STATUS_VERSION_MISMATCH = "status.version-mismatch";
    public static final String STATUS_LAST_POLL = "status.last-poll";
    public static final String STATUS_NEVER_POLLED = "status.never-polled";
    public static final String STATUS_BACKING_OFF = "status.backing-off";
    public static final String STATUS_HELD_UP = "status.held-up";
    public static final String STATUS_SHARED_KEY = "status.shared-key";

    public static final String RELOAD_SUCCESS = "reload.success";
    public static final String RELOAD_FAILED = "reload.failed";

    private MessageKeys() {
    }
}
