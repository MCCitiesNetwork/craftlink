package com.minecraftcitiesnetwork.craftlink.poll;

import java.time.Instant;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * A snapshot of this server's connection to the forum, for /craftlink status.
 *
 * @param heldUpBy what holds sync up in the last cycle, such as the permission plugin's storage, or null
 */
public record ConnectionStatus(@NotNull State state, @Nullable String serverName, @Nullable Instant lastSuccess,
                               long nextDelaySeconds, boolean backingOff, @Nullable String heldUpBy) {

    /** Where the connection stands. */
    public enum State {
        /** No successful handshake yet, the last one failed, or a reload asked for a new one. */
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
