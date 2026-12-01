package com.minecraftcitiesnetwork.craftlink.poll;

import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import org.jetbrains.annotations.NotNull;

/** How a handshake with the forum went. */
public sealed interface HandshakeResult {

    record Connected(@NotNull String serverName) implements HandshakeResult {
    }

    record KeyRejected() implements HandshakeResult {
    }

    record VersionMismatch(int forumVersion) implements HandshakeResult {
    }

    record Unreachable(@NotNull ForumException cause) implements HandshakeResult {
    }
}
