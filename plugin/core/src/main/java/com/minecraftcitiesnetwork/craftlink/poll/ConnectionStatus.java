package com.minecraftcitiesnetwork.craftlink.poll;

import java.time.Instant;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** A snapshot of this server's connection to the forum, for /craftlink status. */
public record ConnectionStatus(@NotNull State state, @Nullable String serverName, @Nullable Instant lastSuccess,
                               long nextDelaySeconds, boolean backingOff) {

    /** Where the connection stands. */
    public enum State {
        /** No successful handshake yet, or the last one failed. */
        NOT_CONNECTED,
        CONNECTED,
        /** The forum refused the key. Polling waits for a reload. */
        KEY_REJECTED,
        /** The forum speaks another API version. Polling waits for a reload. */
        VERSION_MISMATCH;

        /** The setup is wrong, so nothing is sent to the forum until staff fix it and reload. */
        public boolean needsReload() {
            return this == KEY_REJECTED || this == VERSION_MISMATCH;
        }
    }
}
