package com.minecraftcitiesnetwork.craftlink;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.jetbrains.annotations.NotNull;

/** A clock a test moves by hand. Volatile, so a test can move it from another thread. */
public final class MutableClock extends Clock {

    public volatile Instant now;

    public MutableClock(@NotNull Instant now) {
        this.now = now;
    }

    public void advance(@NotNull Duration time) {
        this.now = this.now.plus(time);
    }

    @Override
    public @NotNull ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public @NotNull Clock withZone(@NotNull ZoneId zone) {
        return this;
    }

    @Override
    public @NotNull Instant instant() {
        return this.now;
    }
}
