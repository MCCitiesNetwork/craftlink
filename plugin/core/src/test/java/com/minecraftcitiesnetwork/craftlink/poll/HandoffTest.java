package com.minecraftcitiesnetwork.craftlink.poll;

import com.minecraftcitiesnetwork.craftlink.MutableClock;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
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
    private final Handoff handoff = new Handoff(this.other, this.clock);

    @AfterEach
    void stop() {
        this.other.shutdownNow();
    }

    @Test
    void workThatRunsInTimeReturnsItsResult() throws Exception {
        Assertions.assertEquals("done", this.handoff.call(() -> "done", in(Duration.ofSeconds(5))));
    }

    @Test
    void workStillQueuedAtTheDeadlineNeverRuns() throws Exception {
        // The other thread is busy, as a frozen main thread would be.
        CountDownLatch release = new CountDownLatch(1);
        this.other.execute(() -> await(release));
        AtomicBoolean ran = new AtomicBoolean();

        Assertions.assertThrows(TimeoutException.class,
                () -> this.handoff.run(() -> ran.set(true), in(Duration.ofMillis(50))));

        release.countDown();
        drain();
        Assertions.assertFalse(ran.get(), "work called off at the deadline must not run later");
    }

    @Test
    void workThatStartsAfterTheDeadlineDoesntRunEvenIfTheWaiterHasntGivenUp() {
        // A stall that freezes every thread: the task only gets to start once the deadline has passed.
        MutableClock late = new MutableClock(Instant.parse("2026-12-01T12:00:00Z"));
        Instant deadline = late.now.plusSeconds(10);
        AtomicBoolean ran = new AtomicBoolean();

        Handoff stalled = new Handoff(task -> {
            late.now = deadline.plusSeconds(1);
            task.run();
        }, late);

        Assertions.assertThrows(TimeoutException.class, () -> stalled.run(() -> ran.set(true), deadline));

        Assertions.assertFalse(ran.get());
    }

    @Test
    void aDeadlineAlreadyPastQueuesNothing() {
        List<Runnable> queued = new ArrayList<>();

        Assertions.assertThrows(TimeoutException.class,
                () -> new Handoff(queued::add, this.clock).run(() -> { }, this.clock.instant().minusSeconds(1)));

        Assertions.assertTrue(queued.isEmpty());
    }

    @Test
    void workAlreadyRunningAtTheDeadlineIsWaitedFor() throws Exception {
        List<String> order = new ArrayList<>();

        this.handoff.run(() -> {
            sleep(200);
            order.add("finished");
        }, in(Duration.ofMillis(50)));

        Assertions.assertEquals(List.of("finished"), order);
    }

    @Test
    void aFailureInTheWorkIsThrownToTheCaller() {
        IllegalStateException ex = Assertions.assertThrows(IllegalStateException.class,
                () -> this.handoff.run(() -> {
                    throw new IllegalStateException("boom");
                }, in(Duration.ofSeconds(5))));

        Assertions.assertEquals("boom", ex.getMessage());
    }

    @Test
    void anInterruptedWaitStopsAndTheWorkNeverRuns() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        this.other.execute(() -> await(release));
        AtomicBoolean ran = new AtomicBoolean();
        Thread.currentThread().interrupt();

        Assertions.assertThrows(CancellationException.class,
                () -> this.handoff.run(() -> ran.set(true), in(Duration.ofSeconds(5))));
        Assertions.assertTrue(Thread.interrupted(), "the interrupt is kept for the caller");

        release.countDown();
        drain();
        Assertions.assertFalse(ran.get());
    }

    @Test
    void stoppingCallsOffAWaitingHandoffAtOnceAndItNeverRuns() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        this.other.execute(() -> await(release));
        AtomicBoolean ran = new AtomicBoolean();
        Thread stopper = new Thread(() -> {
            sleep(100);
            this.handoff.stop();
        });
        stopper.start();

        long started = System.nanoTime();
        Assertions.assertThrows(CancellationException.class,
                () -> this.handoff.run(() -> ran.set(true), in(Duration.ofSeconds(30))));
        Assertions.assertTrue(Duration.ofNanos(System.nanoTime() - started).toSeconds() < 5, "no wait for the deadline");

        release.countDown();
        drain();
        Assertions.assertFalse(ran.get());
    }

    @Test
    void anExecutorRefusingTheHandOverIsAStop() {
        Handoff refusing = new Handoff(task -> {
            throw new RejectedExecutionException("disabled");
        }, this.clock);

        CancellationException stop = Assertions.assertThrows(CancellationException.class,
                () -> refusing.run(() -> { }, in(Duration.ofSeconds(5))));
        Assertions.assertInstanceOf(RejectedExecutionException.class, stop.getCause());
    }

    @Test
    void afterAStopNothingIsHandedOver() {
        List<Runnable> queued = new ArrayList<>();
        Handoff stopped = new Handoff(queued::add, this.clock);
        stopped.stop();

        Assertions.assertThrows(CancellationException.class, () -> stopped.run(() -> { }, in(Duration.ofSeconds(5))));
        Assertions.assertTrue(queued.isEmpty());
    }

    @Test
    void anErrorInTheWorkIsThrownToTheCaller() {
        Assertions.assertThrows(NoClassDefFoundError.class, () -> this.handoff.run(() -> {
            throw new NoClassDefFoundError("gone after a jar swap");
        }, in(Duration.ofSeconds(5))));
    }

    private @NotNull Instant in(@NotNull Duration time) {
        return this.clock.instant().plus(time);
    }

    private void drain() throws InterruptedException {
        this.other.shutdown();
        Assertions.assertTrue(this.other.awaitTermination(5, TimeUnit.SECONDS));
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
