package com.minecraftcitiesnetwork.craftlink.poll;

import com.google.gson.JsonObject;
import com.minecraftcitiesnetwork.craftlink.FakeForumApi;
import com.minecraftcitiesnetwork.craftlink.MutableClock;
import com.minecraftcitiesnetwork.craftlink.RecordingLog;
import com.minecraftcitiesnetwork.craftlink.forum.ClaimedJobs;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.Handshake;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import com.minecraftcitiesnetwork.craftlink.job.JobDispatcher;
import com.minecraftcitiesnetwork.craftlink.job.JobHandler;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
    private final List<Instant> deadlines = new ArrayList<>();
    private final List<String> followUpsRun = new ArrayList<>();
    private Runnable followUp = () -> this.followUpsRun.add("follow-up");
    private final Poller poller = poller((job, deadline) -> {
        this.handled.add(job.id());
        this.deadlines.add(deadline);
    }, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void aSuccessfulHandshakeConnects() {
        Assertions.assertEquals(ConnectionStatus.State.CONNECTED, this.poller.handshake());
        Assertions.assertEquals(ConnectionStatus.State.CONNECTED, this.poller.state());
        Assertions.assertEquals("Survival", this.poller.status().serverName());
    }

    @Test
    void aRejectedKeyStopsPollingUntilTheNextHandshake() {
        this.forum.handshake = FakeForumApi.failing(ForumException.Kind.KEY_REJECTED);

        Assertions.assertEquals(ConnectionStatus.State.KEY_REJECTED, this.poller.handshake());
        this.poller.pollOnce();
        this.poller.pollOnce();

        Assertions.assertEquals(1, this.forum.handshakeCalls);
        Assertions.assertEquals(0, this.forum.claimCalls);
        Assertions.assertEquals(1, this.log.count(Level.SEVERE));
    }

    @Test
    void aDifferentApiVersionIsRefusedAndNamesBothVersions() {
        this.forum.handshake = () -> new Handshake(2, "Survival");

        Assertions.assertEquals(ConnectionStatus.State.VERSION_MISMATCH, this.poller.handshake());
        Assertions.assertTrue(this.log.last().contains("1") && this.log.last().contains("2"), this.log.last());
    }

    @Test
    void anUnreachableForumFailsTheHandshakeAndIsRetriedOnTheNextPoll() {
        this.forum.handshake = FakeForumApi.failing(ForumException.Kind.UNREACHABLE);
        Assertions.assertThrows(ForumException.class, this.poller::handshake);
        Assertions.assertEquals(ConnectionStatus.State.NOT_CONNECTED, this.poller.state());

        this.forum.handshake = () -> new Handshake(1, "Survival");
        this.poller.pollOnce();

        Assertions.assertEquals(ConnectionStatus.State.CONNECTED, this.poller.state());
        Assertions.assertEquals(1, this.forum.claimCalls);
    }

    @Test
    void anUnreachableForumAtTheFirstPollBacksOff() {
        this.forum.handshake = FakeForumApi.failing(ForumException.Kind.UNREACHABLE);

        Assertions.assertEquals(20, this.poller.pollOnce());
        Assertions.assertEquals(0, this.forum.claimCalls);
    }

    @Test
    void claimedJobsRunBeforeTheFollowUpsAndTheNextPollWaitsTheBaseInterval() {
        this.poller.handshake();
        this.forum.claim = () -> FakeForumApi.claimed(List.of(job(1), job(2)));

        long delay = this.poller.pollOnce();

        Assertions.assertEquals(List.of(1L, 2L), this.handled);
        Assertions.assertEquals(List.of(1L, 2L), this.forum.completed);
        Assertions.assertEquals(List.of("follow-up"), this.followUpsRun);
        Assertions.assertEquals(10, delay);
        Assertions.assertEquals(NOW, this.poller.status().lastSuccess());
    }

    @Test
    void eachJobsDeadlineIsTheLeaseLessTheMargin() {
        this.poller.handshake();
        this.forum.claim = () -> new ClaimedJobs(List.of(job(1)), Duration.ofSeconds(60));

        this.poller.pollOnce();

        Assertions.assertEquals(List.of(NOW.plusSeconds(60).minus(Poller.LEASE_MARGIN)), this.deadlines);
    }

    @Test
    void jobsLeftWhenTheDeadlinePassesAreNotStartedButTheReportsStillGoOut() {
        MutableClock moving = new MutableClock(NOW);
        Poller slow = poller((job, deadline) -> {
            this.handled.add(job.id());
            // The first job takes the rest of the lease.
            moving.now = deadline;
        }, moving);
        slow.handshake();
        this.forum.claim = () -> FakeForumApi.claimed(List.of(job(1), job(2), job(3)));

        slow.pollOnce();

        Assertions.assertEquals(List.of(1L), this.handled);
        Assertions.assertEquals(List.of(1L), this.forum.completed);
        Assertions.assertTrue(this.forum.failed.isEmpty(), "a job never started must not use up a failed attempt");
        Assertions.assertEquals(List.of("follow-up"), this.followUpsRun, "group and status reports still go out");
    }

    @Test
    void reconnectingHandshakesAgainAndStartsTheBackoffAfresh() {
        this.poller.handshake();
        this.forum.claim = FakeForumApi.failing(ForumException.Kind.UNREACHABLE);
        this.poller.pollOnce();
        this.poller.pollOnce();
        Assertions.assertTrue(this.poller.status().backingOff());

        this.poller.reconnect();

        Assertions.assertEquals(ConnectionStatus.State.NOT_CONNECTED, this.poller.state());
        Assertions.assertFalse(this.poller.status().backingOff());
        this.forum.claim = () -> FakeForumApi.claimed(List.of());
        Assertions.assertEquals(10, this.poller.pollOnce());
        Assertions.assertEquals(2, this.forum.handshakeCalls);
    }

    @Test
    void anUnexpectedFailureBacksOffLikeAnOutage() {
        Assertions.assertEquals(20, this.poller.recordUnexpectedFailure());
        Assertions.assertEquals(40, this.poller.recordUnexpectedFailure());
    }

    @Test
    void aStopFinishesTheJobInHandAndStartsNothingElse() {
        Poller[] self = new Poller[1];
        self[0] = poller((job, deadline) -> {
            this.handled.add(job.id());
            self[0].stop();
        }, Clock.fixed(NOW, ZoneOffset.UTC));
        self[0].handshake();
        this.forum.claim = () -> FakeForumApi.claimed(List.of(job(1), job(2)));

        self[0].pollOnce();

        Assertions.assertEquals(List.of(1L), this.handled);
        Assertions.assertEquals(List.of(1L), this.forum.completed, "the job whose work ran still reports back");
        Assertions.assertTrue(this.followUpsRun.isEmpty());
        self[0].pollOnce();
        Assertions.assertEquals(1, this.forum.claimCalls, "nothing more is claimed after a stop");
    }

    @Test
    void aFullBatchOfJobsPollsAgainAtOnce() {
        this.poller.handshake();
        this.forum.claim = () -> FakeForumApi.claimed(
                IntStream.range(0, Poller.CLAIM_LIMIT).mapToObj(PollerTest::job).toList());

        Assertions.assertEquals(0, this.poller.pollOnce());
    }

    @Test
    void anOutageSkipsTheFollowUpsBacksOffAndWarnsOnce() {
        this.poller.handshake();
        this.forum.claim = FakeForumApi.failing(ForumException.Kind.UNREACHABLE);

        List<Long> delays = List.of(this.poller.pollOnce(), this.poller.pollOnce(), this.poller.pollOnce());

        Assertions.assertEquals(List.of(20L, 40L, 80L), delays);
        Assertions.assertTrue(this.followUpsRun.isEmpty());
        Assertions.assertEquals(1, this.log.count(Level.WARNING));
        Assertions.assertTrue(this.poller.status().backingOff());
    }

    @Test
    void aFailingFollowUpBacksOffToo() {
        this.poller.handshake();
        this.followUp = FakeForumApi.failingCall(ForumException.Kind.SERVER_ERROR);

        Assertions.assertEquals(20, this.poller.pollOnce());
    }

    @Test
    void aKeyRejectedDuringAFollowUpStopsPolling() {
        this.poller.handshake();
        this.followUp = FakeForumApi.failingCall(ForumException.Kind.KEY_REJECTED);

        this.poller.pollOnce();
        this.poller.pollOnce();

        Assertions.assertEquals(ConnectionStatus.State.KEY_REJECTED, this.poller.state());
        Assertions.assertEquals(1, this.forum.claimCalls);
    }

    @Test
    void recoveringFromAnOutageLogsOnceAndResetsTheDelay() {
        this.poller.handshake();
        this.forum.claim = FakeForumApi.failing(ForumException.Kind.SERVER_ERROR);
        this.poller.pollOnce();
        this.forum.claim = () -> FakeForumApi.claimed(List.of());

        Assertions.assertEquals(10, this.poller.pollOnce());
        Assertions.assertEquals(1, this.log.count(Level.INFO));
        Assertions.assertFalse(this.poller.status().backingOff());
    }

    @Test
    void aHandshakeAfterARejectedKeyReconnects() {
        this.forum.handshake = FakeForumApi.failing(ForumException.Kind.KEY_REJECTED);
        this.poller.handshake();
        this.forum.handshake = () -> new Handshake(1, "Survival");

        Assertions.assertEquals(ConnectionStatus.State.CONNECTED, this.poller.handshake());
    }

    /** A poller whose "linked" jobs go to this handler, with one follow-up and a 10-second base interval. */
    private @NotNull Poller poller(@NotNull JobHandler linked, @NotNull Clock clock) {
        return new Poller(this.forum, new JobDispatcher(this.forum, Map.of("linked", linked)),
                List.of(() -> this.followUp.run()), new Backoff(() -> 10), clock, this.log.logger);
    }

    private static @NotNull Job job(long id) {
        return new Job(id, "linked", UUID.randomUUID(), "p" + id, new JsonObject());
    }
}
