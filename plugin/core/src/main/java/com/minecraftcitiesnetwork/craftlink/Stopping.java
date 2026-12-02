package com.minecraftcitiesnetwork.craftlink;

import java.util.concurrent.CancellationException;
import org.jetbrains.annotations.NotNull;

/** How the sync loop says "the plugin is stopping": a {@link CancellationException}, never a failure. */
public final class Stopping {

    private Stopping() {
    }

    /** An interrupted wait anywhere in the loop. Keeps the thread's interrupt flag set for the caller. */
    public static @NotNull CancellationException interrupted(@NotNull InterruptedException interrupted) {
        Thread.currentThread().interrupt();
        CancellationException stopping = now();
        stopping.initCause(interrupted);
        return stopping;
    }

    public static @NotNull CancellationException now() {
        return new CancellationException("CraftLink is stopping");
    }
}
