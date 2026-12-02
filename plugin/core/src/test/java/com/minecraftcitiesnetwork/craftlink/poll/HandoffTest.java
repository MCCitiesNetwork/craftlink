package com.minecraftcitiesnetwork.craftlink.poll;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class HandoffTest {

    private final ExecutorService other = Executors.newSingleThreadExecutor();

    @AfterEach
    void stop() {
        this.other.shutdownNow();
    }

    @Test
    void workThatRunsInTimeReturnsItsResult() throws Exception {
        Assertions.assertEquals("done", Handoff.call(this.other, () -> "done", Duration.ofSeconds(5)));
    }

    @Test
    void workStillQueuedAtTheLimitNeverRuns() throws Exception {
        // The other thread is busy, as a frozen main thread would be.
        CountDownLatch release = new CountDownLatch(1);
        this.other.execute(() -> await(release));
        AtomicBoolean ran = new AtomicBoolean();

        Assertions.assertThrows(TimeoutException.class,
                () -> Handoff.run(this.other, () -> ran.set(true), Duration.ofMillis(50)));

        release.countDown();
        this.other.shutdown();
        Assertions.assertTrue(this.other.awaitTermination(5, TimeUnit.SECONDS));
        Assertions.assertFalse(ran.get(), "work called off at the limit must not run later");
    }

    @Test
    void workAlreadyRunningAtTheLimitIsWaitedFor() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        List<String> order = new ArrayList<>();

        Handoff.run(this.other, () -> {
            started.countDown();
            sleep(200);
            order.add("finished");
        }, Duration.ofMillis(50));

        Assertions.assertEquals(List.of("finished"), order);
    }

    @Test
    void aFailureInTheWorkIsThrownToTheCaller() {
        IllegalStateException ex = Assertions.assertThrows(IllegalStateException.class,
                () -> Handoff.run(this.other, () -> {
                    throw new IllegalStateException("boom");
                }, Duration.ofSeconds(5)));

        Assertions.assertEquals("boom", ex.getMessage());
    }

    @Test
    void aLimitAlreadyPastStillRunsWorkThatStartsAtOnce() throws Exception {
        Assertions.assertEquals("inline", Handoff.call(Runnable::run, () -> "inline", Duration.ofSeconds(-1)));
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
