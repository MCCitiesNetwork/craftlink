package com.minecraftcitiesnetwork.craftlink.poll;

import com.google.gson.JsonObject;
import com.minecraftcitiesnetwork.craftlink.FakeForumApi;
import com.minecraftcitiesnetwork.craftlink.RecordingLog;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.Handshake;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import com.minecraftcitiesnetwork.craftlink.job.JobDispatcher;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.stream.IntStream;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class PollerTest {

    private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");

    private final FakeForumApi forum = new FakeForumApi();
    private final RecordingLog log = new RecordingLog();
    private final List<Long> handled = new ArrayList<>();
    private final List<String> followUpsRun = new ArrayList<>();
    private Supplier<CompletableFuture<Void>> followUp = () -> {
        this.followUpsRun.add("follow-up");
        return CompletableFuture.completedFuture(null);
    };
    private final Poller poller = new Poller(this.forum,
            new JobDispatcher(this.forum, Map.of("linked", job -> {
                this.handled.add(job.id());
                return CompletableFuture.completedFuture(null);
            })),
            List.of(() -> this.followUp.get()), new Backoff(() -> 10), Clock.fixed(NOW, ZoneOffset.UTC), this.log.logger);

    @Test
    void aSuccessfulHandshakeConnects() {
        Assertions.assertEquals(ConnectionStatus.State.CONNECTED, this.poller.handshake().join());
        Assertions.assertEquals(ConnectionStatus.State.CONNECTED, this.poller.state());
        Assertions.assertEquals("Survival", this.poller.status().serverName());
    }

    @Test
    void aRejectedKeyStopsPollingUntilTheNextHandshake() {
        this.forum.handshake = () -> FakeForumApi.failing(ForumException.Kind.KEY_REJECTED);

        Assertions.assertEquals(ConnectionStatus.State.KEY_REJECTED, this.poller.handshake().join());
        this.poller.pollOnce().join();
        this.poller.pollOnce().join();

        Assertions.assertEquals(1, this.forum.handshakeCalls);
        Assertions.assertEquals(0, this.forum.claimCalls);
        Assertions.assertEquals(1, this.log.count(Level.SEVERE));
    }

    @Test
    void aDifferentApiVersionIsRefusedAndNamesBothVersions() {
        this.forum.handshake = () -> CompletableFuture.completedFuture(new Handshake(2, "Survival"));

        Assertions.assertEquals(ConnectionStatus.State.VERSION_MISMATCH, this.poller.handshake().join());
        Assertions.assertTrue(this.log.last().contains("1") && this.log.last().contains("2"), this.log.last());
    }

    @Test
    void anUnreachableForumFailsTheHandshakeAndIsRetriedOnTheNextPoll() {
        this.forum.handshake = () -> FakeForumApi.failing(ForumException.Kind.UNREACHABLE);
        Assertions.assertThrows(CompletionException.class, () -> this.poller.handshake().join());

        this.forum.handshake = () -> CompletableFuture.completedFuture(new Handshake(1, "Survival"));
        this.poller.pollOnce().join();

        Assertions.assertEquals(ConnectionStatus.State.CONNECTED, this.poller.state());
        Assertions.assertEquals(1, this.forum.claimCalls);
    }

    @Test
    void claimedJobsRunBeforeTheFollowUpsAndTheNextPollWaitsTheBaseInterval() {
        this.poller.handshake().join();
        this.forum.claim = () -> CompletableFuture.completedFuture(List.of(job(1), job(2)));

        long delay = this.poller.pollOnce().join();

        Assertions.assertEquals(List.of(1L, 2L), this.handled);
        Assertions.assertEquals(List.of(1L, 2L), this.forum.completed);
        Assertions.assertEquals(List.of("follow-up"), this.followUpsRun);
        Assertions.assertEquals(10, delay);
        Assertions.assertEquals(NOW, this.poller.status().lastSuccess());
    }

    @Test
    void aFullBatchOfJobsPollsAgainAtOnce() {
        this.poller.handshake().join();
        this.forum.claim = () -> CompletableFuture.completedFuture(
                IntStream.range(0, Poller.CLAIM_LIMIT).mapToObj(PollerTest::job).toList());

        Assertions.assertEquals(0, this.poller.pollOnce().join());
    }

    @Test
    void anOutageSkipsTheFollowUpsBacksOffAndWarnsOnce() {
        this.poller.handshake().join();
        this.forum.claim = () -> FakeForumApi.failing(ForumException.Kind.UNREACHABLE);

        List<Long> delays = List.of(this.poller.pollOnce().join(), this.poller.pollOnce().join(),
                this.poller.pollOnce().join());

        Assertions.assertEquals(List.of(20L, 40L, 80L), delays);
        Assertions.assertTrue(this.followUpsRun.isEmpty());
        Assertions.assertEquals(1, this.log.count(Level.WARNING));
        Assertions.assertTrue(this.poller.status().backingOff());
    }

    @Test
    void aFailingFollowUpBacksOffToo() {
        this.poller.handshake().join();
        this.followUp = () -> FakeForumApi.failing(ForumException.Kind.SERVER_ERROR);

        Assertions.assertEquals(20, this.poller.pollOnce().join());
    }

    @Test
    void aKeyRejectedDuringAFollowUpStopsPolling() {
        this.poller.handshake().join();
        this.followUp = () -> FakeForumApi.failing(ForumException.Kind.KEY_REJECTED);

        this.poller.pollOnce().join();
        this.poller.pollOnce().join();

        Assertions.assertEquals(ConnectionStatus.State.KEY_REJECTED, this.poller.state());
        Assertions.assertEquals(1, this.forum.claimCalls);
    }

    @Test
    void recoveringFromAnOutageLogsOnceAndResetsTheDelay() {
        this.poller.handshake().join();
        this.forum.claim = () -> FakeForumApi.failing(ForumException.Kind.SERVER_ERROR);
        this.poller.pollOnce().join();
        this.forum.claim = () -> CompletableFuture.completedFuture(List.of());

        Assertions.assertEquals(10, this.poller.pollOnce().join());
        Assertions.assertEquals(1, this.log.count(Level.INFO));
        Assertions.assertFalse(this.poller.status().backingOff());
    }

    @Test
    void aHandshakeAfterARejectedKeyReconnects() {
        this.forum.handshake = () -> FakeForumApi.failing(ForumException.Kind.KEY_REJECTED);
        this.poller.handshake().join();
        this.forum.handshake = () -> CompletableFuture.completedFuture(new Handshake(1, "Survival"));

        Assertions.assertEquals(ConnectionStatus.State.CONNECTED, this.poller.handshake().join());
    }

    private static @NotNull Job job(long id) {
        return new Job(id, "linked", UUID.randomUUID(), "p" + id, new JsonObject());
    }
}
