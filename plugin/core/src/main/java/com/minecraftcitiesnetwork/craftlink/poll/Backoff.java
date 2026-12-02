package com.minecraftcitiesnetwork.craftlink.poll;

import java.util.function.LongSupplier;
import org.jetbrains.annotations.NotNull;

/**
 * How long to wait before the next poll. While the forum answers, the wait is the configured
 * interval. Each failure doubles it, up to {@link #MAX_SECONDS}, so an outage doesn't flood the
 * forum or the console. Only the CraftLink thread changes it; other threads may read it.
 */
public final class Backoff {

    public static final long MAX_SECONDS = 300;

    private final LongSupplier baseSeconds;
    // 0 means not backing off. Volatile because /craftlink status reads it on the main thread.
    private volatile long current;

    public Backoff(@NotNull LongSupplier baseSeconds) {
        this.baseSeconds = baseSeconds;
    }

    public long delaySeconds() {
        long backingOff = this.current;
        return backingOff == 0 ? this.baseSeconds.getAsLong() : backingOff;
    }

    /** Doubles the wait. Returns true when this failure starts an outage. */
    public boolean recordFailure() {
        long before = this.current;
        long from = before == 0 ? this.baseSeconds.getAsLong() : before;
        this.current = Math.min(MAX_SECONDS, from * 2);
        return before == 0;
    }

    /** Returns to the configured interval. Returns true when this success ends an outage. */
    public boolean recordSuccess() {
        boolean wasBackingOff = this.current != 0;
        this.current = 0;
        return wasBackingOff;
    }

    public boolean backingOff() {
        return this.current != 0;
    }
}
