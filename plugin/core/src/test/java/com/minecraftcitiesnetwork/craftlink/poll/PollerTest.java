package com.minecraftcitiesnetwork.craftlink.poll;

import com.google.gson.JsonObject;
import com.minecraftcitiesnetwork.craftlink.FakeForumApi;
import com.minecraftcitiesnetwork.craftlink.MutableClock;
import com.minecraftcitiesnetwork.craftlink.RecordingLog;
import com.minecraftcitiesnetwork.craftlink.forum.ClaimedJobs;
import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.Handshake;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import com.minecraftcitiesnetwork.craftlink.groups.GroupSource;
import com.minecraftcitiesnetwork.craftlink.job.BatchJobHandler;
import com.minecraftcitiesnetwork.craftlink.job.JobDispatcher;
import com.minecraftcitiesnetwork.craftlink.job.JobHandler;
import com.minecraftcitiesnetwork.craftlink.job.JobOutcome;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.BooleanSupplier;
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
    private Set<String> actions = Set.of();
    private Poller.FollowUp followUp = stopping -> {
        this.followUpsRun.add("follow-up");
        return false;
    };
    private final Poller poller = poller((job, deadline) -> {
        this.handled.add(job.id());
        this.deadlines.add(deadline);
    }, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void theFirstPollHandshakesAndConnects() {
        this.poller.pollOnce();

        Assertions.assertEquals(ConnectionStatus.State.CONNECTED, this.poller.state());
        Assertions.assertEquals("Survival", this.poller.status().serverName());
    }

    @Test
    void aRejectedKeyStopsPollingUntilAReload() {
        this.forum.handshake = FakeForumApi.failing(ForumException.Kind.KEY_REJECTED);

        this.poller.pollOnce();
        this.poller.pollOnce();
        this.poller.pollOnce();

        Assertions.assertEquals(ConnectionStatus.State.KEY_REJECTED, this.poller.state());
        Assertions.assertEquals(1, this.forum.handshakeCalls);
        Assertions.assertEquals(0, this.forum.claimCalls);
        Assertions.assertEquals(1, this.log.count(Level.SEVERE));
    }

    @Test
    void aDifferentApiVersionIsRefusedAndNamesBothVersions() {
        this.forum.handshake = () -> new Handshake(2, "Survival", true, true, true, true, true);

        this.poller.pollOnce();

        Assertions.assertEquals(ConnectionStatus.State.VERSION_MISMATCH, this.poller.state());
        Assertions.assertEquals(0, this.forum.claimCalls);
        Assertions.assertTrue(this.log.last().contains("1") && this.log.last().contains("2"), this.log.last());
    }

    @Test
    void anUnreachableForumAtTheFirstPollBacksOffAndTheNextPollTriesAgain() {
        this.forum.handshake = FakeForumApi.failing(ForumException.Kind.UNREACHABLE);

        Assertions.assertEquals(20, this.poller.pollOnce());
        Assertions.assertEquals(ConnectionStatus.State.NOT_CONNECTED, this.poller.state());
        Assertions.assertEquals(0, this.forum.claimCalls);

        this.forum.handshake = () -> new Handshake(1, "Survival", true, true, true, true, true);
        this.poller.pollOnce();

        Assertions.assertEquals(ConnectionStatus.State.CONNECTED, this.poller.state());
        Assertions.assertEquals(1, this.forum.claimCalls);
    }

    @Test
    void claimedJobsRunBeforeTheFollowUpsAndTheNextPollWaitsTheBaseInterval() {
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
        this.forum.claim = () -> FakeForumApi.claimed(List.of(job(1), job(2), job(3)));

        slow.pollOnce();

        Assertions.assertEquals(List.of(1L), this.handled);
        Assertions.assertEquals(List.of(1L), this.forum.completed);
        Assertions.assertTrue(this.forum.failed.isEmpty(), "a job never started must not use up a failed attempt");
        Assertions.assertEquals(List.of("follow-up"), this.followUpsRun, "group and status reports still go out");
    }

    /** One can take about 35 seconds, and has to be answered while this server still holds it. */
    @Test
    void slowJobsStartOnlyInTheFirstThirdOfTheTime() {
        MutableClock moving = new MutableClock(NOW);
        List<Long> started = new ArrayList<>();
        BatchJobHandler actions = new BatchJobHandler() {
            @Override
            public @NotNull List<JobOutcome> handleAll(@NotNull List<Job> jobs, @NotNull BooleanSupplier mayStart) {
                started.add(jobs.getFirst().id());
                moving.now = moving.now.plusSeconds(8);
                return List.of(JobOutcome.LEFT);
            }

            @Override
            public boolean slow() {
                return true;
            }
        };
        Poller poller = new Poller(this.forum, new JobDispatcher(this.forum, Map.of(), Map.of("linked", actions), this.log.logger),
                List.of(), new Backoff(() -> 10), () -> this.actions, moving, this.log.logger);
        this.forum.claim = () -> new ClaimedJobs(List.of(job(1), job(2), job(3)), Duration.ofSeconds(60));

        poller.pollOnce();

        Assertions.assertEquals(List.of(1L, 2L), started, "at 0 and 8 seconds, not at 16");
    }

    @Test
    void reconnectingHandshakesAgainAndStartsTheBackoffAfresh() {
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
        this.forum.claim = () -> FakeForumApi.claimed(List.of(job(1), job(2)));

        self[0].pollOnce();

        Assertions.assertEquals(List.of(1L), this.handled);
        Assertions.assertEquals(List.of(1L), this.forum.completed, "the job whose work ran still reports back");
        Assertions.assertTrue(this.followUpsRun.isEmpty());
        self[0].pollOnce();
        Assertions.assertEquals(1, this.forum.claimCalls, "nothing more is claimed after a stop");
    }

    @Test
    void aFollowUpSeesAStopMadeWhileItRuns() {
        List<Boolean> seen = new ArrayList<>();
        this.followUp = stopping -> {
            seen.add(stopping.getAsBoolean());
            this.poller.stop();
            seen.add(stopping.getAsBoolean());
            return false;
        };

        this.poller.pollOnce();

        Assertions.assertEquals(List.of(false, true), seen);
    }

    @Test
    void aLeaseNoLongerThanTheMarginIsABadResponseAndRunsNothing() {
        Duration tooShort = Poller.LEASE_MARGIN;
        this.forum.claim = () -> new ClaimedJobs(List.of(job(1)), tooShort);

        Assertions.assertEquals(20, this.poller.pollOnce());

        Assertions.assertTrue(this.handled.isEmpty());
        Assertions.assertTrue(this.forum.failed.isEmpty(), "the job comes back when its lease ends, with no attempt used");
        Assertions.assertTrue(this.followUpsRun.isEmpty());
        Assertions.assertEquals(1, this.log.count(Level.WARNING));
        Assertions.assertTrue(this.log.last().contains(tooShort.toSeconds() + " seconds"), this.log.last());
    }

    @Test
    void aLeaseJustOverTheMarginRunsTheJobs() {
        this.forum.claim = () -> new ClaimedJobs(List.of(job(1)), Poller.LEASE_MARGIN.plusSeconds(1));

        this.poller.pollOnce();

        Assertions.assertEquals(List.of(1L), this.handled);
    }

    @Test
    void aPermissionPluginOutageStopsTheJobsButTheReportsStillGoOutWithoutABackoff() {
        boolean[] down = {true};
        Poller outage = poller((job, deadline) -> {
            this.handled.add(job.id());
            if (down[0]) {
                throw new GroupSource.Unavailable("storage timed out", new IllegalStateException());
            }
        }, Clock.fixed(NOW, ZoneOffset.UTC));
        this.forum.claim = () -> FakeForumApi.claimed(List.of(job(1), job(2)));

        // The forum is fine, so no backoff: the server's status report must keep arriving.
        List<Long> delays = List.of(outage.pollOnce(), outage.pollOnce());

        Assertions.assertEquals(List.of(10L, 10L), delays);
        Assertions.assertEquals(List.of(1L, 1L), this.handled, "no job starts after the outage in its cycle");
        Assertions.assertTrue(this.forum.failed.isEmpty(), "the jobs come back when their lease ends, with no attempt used");
        Assertions.assertTrue(this.forum.completed.isEmpty());
        Assertions.assertEquals(List.of("follow-up", "follow-up"), this.followUpsRun);
        Assertions.assertEquals(1, this.log.count(Level.WARNING), "one warning per outage, not per cycle");
        Assertions.assertEquals(0, this.log.count(Level.SEVERE));
        Assertions.assertFalse(outage.status().backingOff());

        down[0] = false;
        outage.pollOnce();

        Assertions.assertEquals(List.of(1L, 2L), this.forum.completed);
        Assertions.assertEquals(1, this.log.count(Level.INFO), "the end of the outage is logged once");
    }

    @Test
    void aPermissionPluginOutageInOneFollowUpStillRunsTheNext() {
        List<String> ran = new ArrayList<>();
        Poller outage = new Poller(this.forum, new JobDispatcher(this.forum, Map.of(), Map.of(), this.log.logger), List.of(
                stopping -> {
                    throw new GroupSource.Unavailable("storage timed out", new IllegalStateException());
                },
                stopping -> {
                    ran.add("status");
                    return false;
                }), new Backoff(() -> 10), Set::of, Clock.fixed(NOW, ZoneOffset.UTC), this.log.logger);

        List<Long> delays = List.of(outage.pollOnce(), outage.pollOnce());

        Assertions.assertEquals(List.of(10L, 10L), delays);
        Assertions.assertEquals(List.of("status", "status"), ran);
        Assertions.assertEquals(1, this.log.count(Level.WARNING));
    }

    @Test
    void aFullBatchStoppedByAnOutageWaitsTheNormalInterval() {
        Poller outage = poller((job, deadline) -> {
            throw new GroupSource.Unavailable("storage timed out", new IllegalStateException());
        }, Clock.fixed(NOW, ZoneOffset.UTC));
        this.forum.claim = () -> FakeForumApi.claimed(
                IntStream.range(0, Poller.CLAIM_LIMIT).mapToObj(PollerTest::job).toList());

        Assertions.assertEquals(10, outage.pollOnce(), "the rest of the batch is still held; claiming more would loop");
    }

    @Test
    void aFullBatchThatRanStillPollsAgainSoonWhenOnlyAFollowUpMetAnOutage() {
        this.followUp = stopping -> {
            throw new GroupSource.Unavailable("storage timed out", new IllegalStateException());
        };
        this.forum.claim = () -> FakeForumApi.claimed(
                IntStream.range(0, Poller.CLAIM_LIMIT).mapToObj(PollerTest::job).toList());

        Assertions.assertEquals(Poller.BATCH_PAUSE_SECONDS, this.poller.pollOnce());
    }

    @Test
    void aForumWithoutBatchCallsIsClaimedFromInSmallerBatches() {
        this.forum.handshake = () -> new Handshake(1, "Survival", false, true, true, true, true);
        this.forum.claim = () -> FakeForumApi.claimed(
                IntStream.range(0, Poller.CLAIM_LIMIT_WITHOUT_BATCH).mapToObj(PollerTest::job).toList());

        Assertions.assertEquals(Poller.BATCH_PAUSE_SECONDS, this.poller.pollOnce(), "a full small batch still means more wait");
        Assertions.assertEquals(List.of(Poller.CLAIM_LIMIT_WITHOUT_BATCH), this.forum.claimLimits);
    }

    @Test
    void theStatusNamesWhatHoldsSyncUpUntilItClears() {
        boolean[] down = {true};
        this.followUp = stopping -> {
            if (down[0]) {
                throw new GroupSource.Unavailable("LuckPerms took over 10 seconds", new IllegalStateException());
            }
            return false;
        };

        this.poller.pollOnce();
        Assertions.assertEquals("LuckPerms took over 10 seconds", this.poller.status().heldUpBy());

        down[0] = false;
        this.poller.pollOnce();
        Assertions.assertNull(this.poller.status().heldUpBy());
    }

    @Test
    void anOwedReportIsSentBeforeTheNextClaim() {
        this.forum.claim = () -> FakeForumApi.claimed(List.of(job(1)));
        this.forum.completeReply = FakeForumApi.failingCall(ForumException.Kind.UNREACHABLE);
        Assertions.assertEquals(20, this.poller.pollOnce());

        this.forum.completeReply = () -> { };
        List<List<Long>> completedAtClaim = new ArrayList<>();
        this.forum.claim = () -> {
            completedAtClaim.add(List.copyOf(this.forum.completed));
            return FakeForumApi.claimed(List.of());
        };
        this.poller.pollOnce();

        Assertions.assertEquals(List.of(List.of(1L)), completedAtClaim);
        Assertions.assertEquals(List.of(1L), this.handled, "the job ran once");
    }

    @Test
    void anOwedReportThatKeepsGettingAServerErrorDoesntHoldUpSync() {
        this.forum.claim = () -> FakeForumApi.claimed(List.of(job(1)));
        this.forum.completeReply = FakeForumApi.failingCall(ForumException.Kind.SERVER_ERROR);

        List<Long> delays = List.of(this.poller.pollOnce(), this.poller.pollOnce());

        Assertions.assertEquals(List.of(10L, 10L), delays);
        Assertions.assertEquals(List.of("follow-up", "follow-up"), this.followUpsRun, "the status report still goes out");
        Assertions.assertEquals(List.of(1L), this.handled, "claimed again, but not run again");
    }

    @Test
    void whileJobReportsKeepFailingFewReportsGoOutEachCycleAndNoMoreJobsAreClaimed() {
        long[] nextId = {1};
        this.forum.claim = () -> FakeForumApi.claimed(
                IntStream.range(0, Poller.CLAIM_LIMIT).mapToObj(i -> job(nextId[0]++)).toList());
        int[] reportsSent = {0};
        boolean[] failing = {true};
        this.forum.completeReply = () -> {
            reportsSent[0]++;
            if (failing[0]) {
                throw new ForumException(ForumException.Kind.SERVER_ERROR, "500");
            }
        };

        List<Integer> reportsPerCycle = new ArrayList<>();
        List<Long> delays = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            reportsSent[0] = 0;
            delays.add(this.poller.pollOnce());
            reportsPerCycle.add(reportsSent[0]);
        }

        Assertions.assertTrue(reportsPerCycle.stream().allMatch(sent -> sent <= 2 * Poller.CLAIM_LIMIT), reportsPerCycle.toString());
        Assertions.assertTrue(this.forum.claimCalls <= 2, "claiming pauses: " + this.forum.claimCalls);
        Assertions.assertEquals(10L, delays.getLast(), "a paused cycle doesn't poll again at once");
        Assertions.assertEquals(10, this.followUpsRun.size(), "the status report still goes out every cycle");
        Assertions.assertEquals(Poller.REPORTS_NOT_LANDING, this.poller.status().heldUpBy());
        long warnings = this.log.messages().stream().filter(line -> line.startsWith("Sync is held up")).count();
        Assertions.assertEquals(1, warnings, this.log.messages().toString());

        failing[0] = false;
        for (int i = 0; i < 10; i++) {
            this.poller.pollOnce();
        }

        Assertions.assertEquals(new TreeSet<>(this.handled), new TreeSet<>(this.forum.completed),
                "every job that ran is reported in the end");
        Assertions.assertEquals(this.handled.size(), new HashSet<>(this.handled).size(), "no job ran twice");
        Assertions.assertTrue(this.forum.claimCalls > 2, "claiming starts again");
        Assertions.assertNull(this.poller.status().heldUpBy());
    }

    @Test
    void aForumFailureForgetsWhatHeldSyncUpWithoutLoggingThatItEnded() {
        boolean[] down = {true};
        this.followUp = stopping -> {
            if (down[0]) {
                throw new GroupSource.Unavailable("storage timed out", new IllegalStateException());
            }
            return false;
        };
        this.poller.pollOnce();
        Assertions.assertEquals("storage timed out", this.poller.status().heldUpBy());

        down[0] = false;
        this.forum.claim = FakeForumApi.failing(ForumException.Kind.UNREACHABLE);
        this.poller.pollOnce();
        Assertions.assertNull(this.poller.status().heldUpBy(), "nothing is known about it while the forum is down");

        this.forum.claim = () -> FakeForumApi.claimed(List.of());
        this.poller.pollOnce();
        Assertions.assertTrue(this.log.messages().stream().noneMatch(line -> line.contains("no longer held up")),
                this.log.messages().toString());
    }

    @Test
    void aReconnectForgetsWhatHeldSyncUp() {
        // A reload may end in a version mismatch, and no cycle runs to say the old cause is gone.
        this.followUp = stopping -> {
            throw new GroupSource.Unavailable("storage timed out", new IllegalStateException());
        };
        this.poller.pollOnce();

        this.poller.reconnect();

        Assertions.assertNull(this.poller.status().heldUpBy());
    }

    @Test
    void aRejectedKeyForgetsWhatHeldSyncUp() {
        this.followUp = stopping -> {
            throw new GroupSource.Unavailable("storage timed out", new IllegalStateException());
        };
        this.poller.pollOnce();

        this.forum.claim = FakeForumApi.failing(ForumException.Kind.KEY_REJECTED);
        this.poller.pollOnce();

        Assertions.assertNull(this.poller.status().heldUpBy());
    }

    @Test
    void aFullBatchThatRanOutOfLeaseStillPollsAgainSoon() {
        MutableClock moving = new MutableClock(NOW);
        Poller slow = poller((job, deadline) -> moving.now = deadline, moving);
        this.forum.claim = () -> FakeForumApi.claimed(
                IntStream.range(0, Poller.CLAIM_LIMIT).mapToObj(PollerTest::job).toList());

        Assertions.assertEquals(Poller.BATCH_PAUSE_SECONDS, slow.pollOnce(), "the rest are held, but more jobs are likely waiting");
    }

    @Test
    void aFullBatchOfJobsPollsAgainAfterAShortPause() {
        // More jobs are likely waiting, but back-to-back cycles would run into rate limits in front of the forum.
        this.forum.claim = () -> FakeForumApi.claimed(
                IntStream.range(0, Poller.CLAIM_LIMIT).mapToObj(PollerTest::job).toList());

        Assertions.assertEquals(Poller.BATCH_PAUSE_SECONDS, this.poller.pollOnce());
        Assertions.assertTrue(Poller.BATCH_PAUSE_SECONDS > 0 && Poller.BATCH_PAUSE_SECONDS < 10);
    }

    @Test
    void aFollowUpWithMoreWaitingMakesTheNextCycleStartSoon() {
        this.followUp = stopping -> true;

        Assertions.assertEquals(Poller.BATCH_PAUSE_SECONDS, this.poller.pollOnce());
    }

    @Test
    void aFollowUpWithNothingWaitingLeavesThePollInterval() {
        this.followUp = stopping -> false;

        Assertions.assertEquals(10, this.poller.pollOnce());
    }

    @Test
    void aFollowUpWithMoreWaitingDoesNotShortenABackoff() {
        Poller backingOff = new Poller(this.forum, new JobDispatcher(this.forum, Map.of(), Map.of(), this.log.logger),
                List.of(stopping -> true, stopping -> {
                    throw new ForumException(ForumException.Kind.UNREACHABLE, "down");
                }), new Backoff(() -> 10), Set::of, Clock.fixed(NOW, ZoneOffset.UTC), this.log.logger);

        Assertions.assertEquals(20, backingOff.pollOnce());
    }

    @Test
    void aBatchClaimsAsManyJobsAsTheForumAllows() {
        Assertions.assertEquals(ForumApi.BATCH_LIMIT, Poller.CLAIM_LIMIT);
    }

    @Test
    void aClaimAsksForTheActionsThisServerCanDoNow() {
        this.poller.pollOnce();
        this.actions = Set.of("punishment");
        this.poller.pollOnce();

        Assertions.assertEquals(List.of(Set.of("linked", "unlinked", "resync"),
                Set.of("linked", "unlinked", "resync", "punishment_action")), this.forum.claimTypes);
    }

    @Test
    void aForumWithoutActionsIsOfferedNone() {
        this.forum.handshake = () -> new Handshake(1, "Survival", true, true, false, true, true);
        this.actions = Set.of("punishment", "deportation");

        this.poller.pollOnce();

        Assertions.assertEquals(List.of(Set.of("linked", "unlinked", "resync")), this.forum.claimTypes);
    }

    @Test
    void aRateLimitWaitsAsLongAsTheForumAsksUpToTheLongestBackoff() {
        long[] asked = {42};
        this.forum.claim = () -> {
            throw new ForumException(ForumException.Kind.UNREACHABLE, "429", Duration.ofSeconds(asked[0]));
        };
        Assertions.assertEquals(42, this.poller.pollOnce());

        asked[0] = 100_000;
        Assertions.assertEquals(Backoff.MAX_SECONDS, this.poller.pollOnce());

        asked[0] = 1;
        long backoff = this.poller.pollOnce();
        Assertions.assertTrue(backoff > 1, "a shorter ask than the backoff's own delay waits the backoff: " + backoff);
    }

    @Test
    void anOutageSkipsTheFollowUpsBacksOffAndWarnsOnce() {
        this.forum.claim = FakeForumApi.failing(ForumException.Kind.UNREACHABLE);

        List<Long> delays = List.of(this.poller.pollOnce(), this.poller.pollOnce(), this.poller.pollOnce());

        Assertions.assertEquals(List.of(20L, 40L, 80L), delays);
        Assertions.assertTrue(this.followUpsRun.isEmpty());
        Assertions.assertEquals(1, this.log.count(Level.WARNING));
        Assertions.assertTrue(this.poller.status().backingOff());
    }

    @Test
    void aFailingFollowUpBacksOffToo() {
        this.followUp = stopping -> FakeForumApi.<Boolean>failing(ForumException.Kind.SERVER_ERROR).get();

        Assertions.assertEquals(20, this.poller.pollOnce());
    }

    @Test
    void aKeyRejectedDuringAFollowUpStopsPolling() {
        this.followUp = stopping -> FakeForumApi.<Boolean>failing(ForumException.Kind.KEY_REJECTED).get();

        this.poller.pollOnce();
        this.poller.pollOnce();

        Assertions.assertEquals(ConnectionStatus.State.KEY_REJECTED, this.poller.state());
        Assertions.assertEquals(1, this.forum.claimCalls);
    }

    @Test
    void recoveringFromAnOutageLogsOnceAndResetsTheDelay() {
        this.forum.claim = FakeForumApi.failing(ForumException.Kind.SERVER_ERROR);
        this.poller.pollOnce();
        this.forum.claim = () -> FakeForumApi.claimed(List.of());

        Assertions.assertEquals(10, this.poller.pollOnce());
        Assertions.assertEquals(1, this.log.count(Level.INFO));
        Assertions.assertFalse(this.poller.status().backingOff());
    }

    @Test
    void aReconnectAfterARejectedKeyConnects() {
        this.forum.handshake = FakeForumApi.failing(ForumException.Kind.KEY_REJECTED);
        this.poller.pollOnce();
        this.forum.handshake = () -> new Handshake(1, "Survival", true, true, true, true, true);

        this.poller.reconnect();
        this.poller.pollOnce();

        Assertions.assertEquals(ConnectionStatus.State.CONNECTED, this.poller.state());
        Assertions.assertEquals(1, this.forum.claimCalls);
    }

    /** A poller whose "linked" jobs go to this handler, with one follow-up and a 10-second base interval. */
    private @NotNull Poller poller(@NotNull JobHandler linked, @NotNull Clock clock) {
        return new Poller(this.forum, new JobDispatcher(this.forum, Map.of("linked", linked), Map.of(), this.log.logger),
                List.of(stopping -> this.followUp.run(stopping)), new Backoff(() -> 10), () -> this.actions, clock, this.log.logger);
    }

    private static @NotNull Job job(long id) {
        return new Job(id, "linked", UUID.randomUUID(), "p" + id, new JsonObject());
    }
}
