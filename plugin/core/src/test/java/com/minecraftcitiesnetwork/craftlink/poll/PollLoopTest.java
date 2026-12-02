package com.minecraftcitiesnetwork.craftlink.poll;

import com.minecraftcitiesnetwork.craftlink.FakeForumApi;
import com.minecraftcitiesnetwork.craftlink.RecordingLog;
import com.minecraftcitiesnetwork.craftlink.job.JobDispatcher;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.logging.Level;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/** The loop on a real single-thread scheduler, as on a server, with a 10-second base interval. */
class PollLoopTest {

    private final FakeForumApi forum = new FakeForumApi();
    private final RecordingLog log = new RecordingLog();
    private final ScheduledThreadPoolExecutor pool = new ScheduledThreadPoolExecutor(1);
    private Runnable followUp = () -> { };
    private final Poller poller = new Poller(this.forum, new JobDispatcher(this.forum, Map.of()),
            List.of(() -> this.followUp.run()), new Backoff(() -> 10), Clock.systemUTC(), this.log.logger);
    private final PollLoop loop = new PollLoop(this.pool, this.poller, this.log.logger);

    @AfterEach
    void stop() {
        this.pool.shutdownNow();
    }

    @Test
    void theFirstCycleRunsAtOnceAndTheNextIsScheduled() throws Exception {
        this.loop.start();

        awaitOnLoop(() -> this.forum.claimCalls == 1);
        Assertions.assertEquals(1, onLoop(this::liveTasks));
    }

    @Test
    void aReconnectBringsTheNextCycleForwardWithAFreshHandshake() throws Exception {
        this.loop.start();
        awaitOnLoop(() -> this.forum.claimCalls == 1);

        this.loop.reconnect(() -> { }).get(5, TimeUnit.SECONDS);

        // Well before the 10-second interval.
        awaitOnLoop(() -> this.forum.claimCalls == 2);
        Assertions.assertEquals(2, onLoop(() -> this.forum.handshakeCalls));
        Assertions.assertEquals(1, onLoop(this::liveTasks), "still one chain of cycles");
    }

    @Test
    void twoReconnectsInARowStillLeaveOneChain() throws Exception {
        this.loop.start();
        awaitOnLoop(() -> this.forum.claimCalls == 1);

        this.loop.reconnect(() -> { });
        this.loop.reconnect(() -> { }).get(5, TimeUnit.SECONDS);
        awaitOnLoop(() -> this.forum.claimCalls >= 2);

        Assertions.assertEquals(1, onLoop(this::liveTasks));
    }

    @Test
    void anErrorInACycleIsLoggedAndTheLoopCarriesOn() throws Exception {
        this.followUp = () -> {
            throw new NoClassDefFoundError("gone after a jar swap");
        };

        this.loop.start();
        awaitOnLoop(() -> this.forum.claimCalls == 1);

        Assertions.assertEquals(1, onLoop(this::liveTasks), "the next cycle is still scheduled");
        Assertions.assertEquals(1, this.log.count(Level.SEVERE));
        Assertions.assertTrue(this.poller.status().backingOff());
    }

    @Test
    void aReconnectAppliesTheSettingsOnTheLoopThread() throws Exception {
        this.loop.start();
        Thread[] appliedOn = new Thread[1];
        Thread loopThread = this.pool.submit(Thread::currentThread).get(5, TimeUnit.SECONDS);

        this.loop.reconnect(() -> appliedOn[0] = Thread.currentThread()).get(5, TimeUnit.SECONDS);

        Assertions.assertSame(loopThread, appliedOn[0]);
    }

    @Test
    void aReconnectWhileShuttingDownSchedulesNothing() throws Exception {
        this.loop.start();
        awaitOnLoop(() -> this.forum.claimCalls == 1);

        // On the loop thread, as the plugin stops: the scheduled cycle is still live, so it is
        // called off, and scheduling its replacement is refused quietly.
        CompletableFuture<Void> reconnect = this.pool.submit(() -> {
            this.pool.shutdown();
            return this.loop.reconnect(() -> { });
        }).get(5, TimeUnit.SECONDS);

        Assertions.assertThrows(ExecutionException.class, () -> reconnect.get(5, TimeUnit.SECONDS),
                "a reconnect after the stop is refused, not queued");
    }

    @Test
    void aStoppedPollerEndsTheLoop() throws Exception {
        this.poller.stop();

        this.loop.start();

        Assertions.assertEquals(0, onLoop(this::liveTasks));
        Assertions.assertEquals(0, onLoop(() -> this.forum.claimCalls));
    }

    /** Scheduled cycles that haven't been called off. */
    private long liveTasks() {
        return this.pool.getQueue().stream().filter(task -> !((Future<?>) task).isCancelled()).count();
    }

    /** Reads on the loop's own thread, after whatever it was doing. */
    private <T> T onLoop(@NotNull Supplier<T> read) throws Exception {
        return this.pool.submit(read::get).get(5, TimeUnit.SECONDS);
    }

    private void awaitOnLoop(@NotNull Supplier<Boolean> condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (!onLoop(condition)) {
            Assertions.assertTrue(System.nanoTime() < deadline, "timed out waiting for the loop");
            Thread.sleep(10);
        }
    }
}
