package com.minecraftcitiesnetwork.craftlink.poll;

import com.google.gson.JsonObject;
import com.minecraftcitiesnetwork.craftlink.FakeForumApi;
import com.minecraftcitiesnetwork.craftlink.RecordingLog;
import com.minecraftcitiesnetwork.craftlink.forum.ClaimedJobs;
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
import java.util.logging.Level;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class PollerTest {

    private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");

    private final FakeForumApi forum = new FakeForumApi();
    private final RecordingLog log = new RecordingLog();
    private final List<Long> handled = new ArrayList<>();
    private final Poller poller = new Poller(this.forum,
            new JobDispatcher(this.forum, Map.of("linked", job -> {
                this.handled.add(job.id());
                return CompletableFuture.completedFuture(null);
            })),
            new Backoff(() -> 10), Clock.fixed(NOW, ZoneOffset.UTC), this.log.logger);

    @Test
    void aSuccessfulHandshakeConnects() {
        Assertions.assertEquals(new HandshakeResult.Connected("Survival"), this.poller.handshake().join());
        Assertions.assertEquals(ConnectionStatus.State.CONNECTED, this.poller.status().state());
        Assertions.assertEquals("Survival", this.poller.status().serverName());
    }

    @Test
    void aRejectedKeyStopsPollingUntilTheNextHandshake() {
        this.forum.handshake = () -> FakeForumApi.failing(ForumException.Kind.KEY_REJECTED);

        Assertions.assertEquals(new HandshakeResult.KeyRejected(), this.poller.handshake().join());
        this.poller.pollOnce().join();
        this.poller.pollOnce().join();

        Assertions.assertEquals(ConnectionStatus.State.KEY_REJECTED, this.poller.status().state());
        Assertions.assertEquals(1, this.forum.handshakeCalls);
        Assertions.assertEquals(0, this.forum.claimCalls);
        Assertions.assertEquals(1, this.log.count(Level.SEVERE));
    }

    @Test
    void aDifferentApiVersionIsRefusedAndNamesBothVersions() {
        this.forum.handshake = () -> CompletableFuture.completedFuture(new Handshake(2, "2.0.0", "Survival"));

        Assertions.assertEquals(new HandshakeResult.VersionMismatch(2), this.poller.handshake().join());
        Assertions.assertEquals(ConnectionStatus.State.VERSION_MISMATCH, this.poller.status().state());
        Assertions.assertTrue(this.log.last().contains("1") && this.log.last().contains("2"), this.log.last());
    }

    @Test
    void anUnreachableForumAtStartIsRetriedOnTheNextPoll() {
        this.forum.handshake = () -> FakeForumApi.failing(ForumException.Kind.UNREACHABLE);
        this.poller.handshake().join();

        this.forum.handshake = () -> CompletableFuture.completedFuture(new Handshake(1, "0.1.0", "Survival"));
        this.poller.pollOnce().join();

        Assertions.assertEquals(ConnectionStatus.State.CONNECTED, this.poller.status().state());
        Assertions.assertEquals(1, this.forum.claimCalls);
    }

    @Test
    void claimedJobsAreDispatchedAndTheNextPollWaitsTheBaseInterval() {
        this.poller.handshake().join();
        this.forum.claim = () -> CompletableFuture.completedFuture(new ClaimedJobs(List.of(
                new Job(1, "linked", UUID.randomUUID(), "a", new JsonObject()),
                new Job(2, "linked", UUID.randomUUID(), "b", new JsonObject())), 60));

        long delay = this.poller.pollOnce().join();

        Assertions.assertEquals(List.of(1L, 2L), this.handled);
        Assertions.assertEquals(List.of(1L, 2L), this.forum.completed);
        Assertions.assertEquals(10, delay);
        Assertions.assertEquals(NOW, this.poller.status().lastSuccess());
    }

    @Test
    void anOutageBacksOffAndWarnsOnce() {
        this.poller.handshake().join();
        this.forum.claim = () -> FakeForumApi.failing(ForumException.Kind.UNREACHABLE);

        List<Long> delays = List.of(this.poller.pollOnce().join(), this.poller.pollOnce().join(),
                this.poller.pollOnce().join());

        Assertions.assertEquals(List.of(20L, 40L, 80L), delays);
        Assertions.assertEquals(1, this.log.count(Level.WARNING));
        Assertions.assertTrue(this.poller.status().backingOff());
    }

    @Test
    void recoveringFromAnOutageLogsOnceAndResetsTheDelay() {
        this.poller.handshake().join();
        this.forum.claim = () -> FakeForumApi.failing(ForumException.Kind.SERVER_ERROR);
        this.poller.pollOnce().join();
        this.forum.claim = () -> CompletableFuture.completedFuture(new ClaimedJobs(List.of(), 60));

        long delay = this.poller.pollOnce().join();

        Assertions.assertEquals(10, delay);
        Assertions.assertEquals(1, this.log.count(Level.INFO));
        Assertions.assertFalse(this.poller.status().backingOff());
    }

    @Test
    void aKeyRevokedWhilePollingStopsPolling() {
        this.poller.handshake().join();
        this.forum.claim = () -> FakeForumApi.failing(ForumException.Kind.KEY_REJECTED);

        this.poller.pollOnce().join();
        this.poller.pollOnce().join();

        Assertions.assertEquals(ConnectionStatus.State.KEY_REJECTED, this.poller.status().state());
        Assertions.assertEquals(1, this.forum.claimCalls);
    }

    @Test
    void aHandshakeAfterARejectedKeyReconnects() {
        this.forum.handshake = () -> FakeForumApi.failing(ForumException.Kind.KEY_REJECTED);
        this.poller.handshake().join();
        this.forum.handshake = () -> CompletableFuture.completedFuture(new Handshake(1, "0.1.0", "Survival"));

        this.poller.handshake().join();

        Assertions.assertEquals(ConnectionStatus.State.CONNECTED, this.poller.status().state());
    }
}
