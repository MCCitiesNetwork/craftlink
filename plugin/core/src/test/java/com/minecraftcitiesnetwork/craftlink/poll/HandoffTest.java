package com.minecraftcitiesnetwork.craftlink.poll;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class HandoffTest {

    private final ExecutorService other = Executors.newSingleThreadExecutor();
    private final Clock clock = Clock.systemUTC();

    @AfterEach
    void stop() {
        this.other.shutdownNow();
    }

    @Test
    void workThatRunsInTimeReturnsItsResult() throws Exception {
        Assertions.assertEquals("done", Handoff.call(this.other, () -> "done", in(Duration.ofSeconds(5)), this.clock));
    }

    @Test
    void workStillQueuedAtTheDeadlineNeverRuns() throws Exception {
        // The other thread is busy, as a frozen main thread would be.
        CountDownLatch release = new CountDownLatch(1);
        this.other.execute(() -> await(release));
        AtomicBoolean ran = new AtomicBoolean();

        Assertions.assertThrows(TimeoutException.class,
                () -> Handoff.run(this.other, () -> ran.set(true), in(Duration.ofMillis(50)), this.clock));

        release.countDown();
        drain();
        Assertions.assertFalse(ran.get(), "work called off at the deadline must not run later");
    }

    @Test
    void workThatStartsAfterTheDeadlineDoesntRunEvenIfTheWaiterHasntGivenUp() {
        // A stall that freezes every thread: the task only gets to start once the deadline has passed.
        MovableClock late = new MovableClock(Instant.parse("2026-12-01T12:00:00Z"));
        Instant deadline = late.now.plusSeconds(10);
        AtomicBoolean ran = new AtomicBoolean();

        Assertions.assertThrows(TimeoutException.class, () -> Handoff.run(task -> {
            late.now = deadline.plusSeconds(1);
            task.run();
        }, () -> ran.set(true), deadline, late));

        Assertions.assertFalse(ran.get());
    }

    @Test
    void aDeadlineAlreadyPastQueuesNothing() {
        List<Runnable> queued = new ArrayList<>();

        Assertions.assertThrows(TimeoutException.class,
                () -> Handoff.run(queued::add, () -> { }, this.clock.instant().minusSeconds(1), this.clock));

        Assertions.assertTrue(queued.isEmpty());
    }

    @Test
    void workAlreadyRunningAtTheDeadlineIsWaitedFor() throws Exception {
        List<String> order = new ArrayList<>();

        Handoff.run(this.other, () -> {
            sleep(200);
            order.add("finished");
        }, in(Duration.ofMillis(50)), this.clock);

        Assertions.assertEquals(List.of("finished"), order);
    }

    @Test
    void aFailureInTheWorkIsThrownToTheCaller() {
        IllegalStateException ex = Assertions.assertThrows(IllegalStateException.class,
                () -> Handoff.run(this.other, () -> {
                    throw new IllegalStateException("boom");
                }, in(Duration.ofSeconds(5)), this.clock));

        Assertions.assertEquals("boom", ex.getMessage());
    }

    @Test
    void anInterruptedWaitStopsAndTheWorkNeverRuns() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        this.other.execute(() -> await(release));
        AtomicBoolean ran = new AtomicBoolean();
        Thread.currentThread().interrupt();

        Assertions.assertThrows(CancellationException.class,
                () -> Handoff.run(this.other, () -> ran.set(true), in(Duration.ofSeconds(5)), this.clock));
        Assertions.assertTrue(Thread.interrupted(), "the interrupt is kept for the caller");

        release.countDown();
        drain();
        Assertions.assertFalse(ran.get());
    }

    private @NotNull Instant in(@NotNull Duration time) {
        return this.clock.instant().plus(time);
    }

    private void drain() throws InterruptedException {
        this.other.shutdown();
        Assertions.assertTrue(this.other.awaitTermination(5, TimeUnit.SECONDS));
    }

    private static final class MovableClock extends Clock {
        volatile Instant now;

        MovableClock(@NotNull Instant now) {
            this.now = now;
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

    private static void await(@NotNull CountDownLatch latch) {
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
