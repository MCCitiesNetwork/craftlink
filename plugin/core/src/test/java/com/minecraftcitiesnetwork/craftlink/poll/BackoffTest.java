package com.minecraftcitiesnetwork.craftlink.poll;

import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class BackoffTest {

    @Test
    void withoutFailuresTheDelayIsTheBaseInterval() {
        Assertions.assertEquals(10, new Backoff(() -> 10).delaySeconds());
    }

    @Test
    void eachFailureDoublesTheDelayUpToFiveMinutes() {
        Backoff backoff = new Backoff(() -> 10);
        long[] expected = {20, 40, 80, 160, 300, 300};
        for (long delay : expected) {
            backoff.recordFailure();
            Assertions.assertEquals(delay, backoff.delaySeconds());
        }
    }

    @Test
    void onlyTheFirstFailureStartsAnOutage() {
        Backoff backoff = new Backoff(() -> 10);
        Assertions.assertTrue(backoff.recordFailure());
        Assertions.assertFalse(backoff.recordFailure());
        Assertions.assertTrue(backoff.backingOff());
    }

    @Test
    void aSuccessAfterFailuresEndsTheOutageAndResetsTheDelay() {
        Backoff backoff = new Backoff(() -> 10);
        backoff.recordFailure();
        Assertions.assertTrue(backoff.recordSuccess());
        Assertions.assertEquals(10, backoff.delaySeconds());
        Assertions.assertFalse(backoff.backingOff());
    }

    @Test
    void aSuccessWithoutAnOutageEndsNothing() {
        Assertions.assertFalse(new Backoff(() -> 10).recordSuccess());
    }

    @Test
    void aChangedBaseIntervalIsUsedAtOnce() {
        AtomicLong base = new AtomicLong(10);
        Backoff backoff = new Backoff(base::get);
        base.set(30);
        Assertions.assertEquals(30, backoff.delaySeconds());
    }
}
