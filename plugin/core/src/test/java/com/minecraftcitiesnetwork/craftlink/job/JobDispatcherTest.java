package com.minecraftcitiesnetwork.craftlink.job;

import com.google.gson.JsonObject;
import com.minecraftcitiesnetwork.craftlink.FakeForumApi;
import com.minecraftcitiesnetwork.craftlink.RecordingLog;
import com.minecraftcitiesnetwork.craftlink.Stopping;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import com.minecraftcitiesnetwork.craftlink.groups.GroupSource;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.logging.Level;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class JobDispatcherTest {

    private static final Instant DEADLINE = Instant.parse("2026-12-01T12:00:50Z");
    private static final int LIMIT = 20;

    private final FakeForumApi forum = new FakeForumApi();
    private final RecordingLog log = new RecordingLog();
    private int runs;
    private final JobDispatcher counting = dispatcher("linked", (job, deadline) -> this.runs++);

    @Test
    void aHandledJobIsCompleted() {
        JobDispatcher dispatcher = dispatcher("linked", (job, deadline) -> { });

        dispatcher.dispatch(job(12, "linked"), DEADLINE);

        Assertions.assertEquals(List.of(12L), this.forum.completed);
        Assertions.assertTrue(this.forum.failed.isEmpty());
    }

    @Test
    void theHandlerGetsTheJobsDeadline() {
        Instant[] seen = new Instant[1];
        JobDispatcher dispatcher = dispatcher("linked", (job, deadline) -> seen[0] = deadline);

        dispatcher.dispatch(job(12, "linked"), DEADLINE);

        Assertions.assertEquals(DEADLINE, seen[0]);
    }

    @Test
    void aHandlerFailureIsReportedWithItsMessage() {
        JobDispatcher dispatcher = dispatcher("linked", (job, deadline) -> {
            throw new IllegalStateException("no forum user");
        });

        dispatcher.dispatch(job(12, "linked"), DEADLINE);

        Assertions.assertEquals(Map.of(12L, "no forum user"), this.forum.failed);
        Assertions.assertTrue(this.forum.completed.isEmpty());
    }

    @Test
    void aFailureWithoutAMessageIsReportedByItsType() {
        JobDispatcher dispatcher = dispatcher("linked", (job, deadline) -> {
            throw new NullPointerException();
        });

        dispatcher.dispatch(job(12, "linked"), DEADLINE);

        Assertions.assertEquals(Map.of(12L, "NullPointerException"), this.forum.failed);
    }

    @Test
    void stoppingIsNeitherCompletedNorFailed() {
        JobDispatcher dispatcher = dispatcher("linked", (job, deadline) -> {
            throw Stopping.now();
        });

        Assertions.assertThrows(CancellationException.class, () -> dispatcher.dispatch(job(12, "linked"), DEADLINE));

        Assertions.assertTrue(this.forum.completed.isEmpty());
        Assertions.assertTrue(this.forum.failed.isEmpty());
    }

    @Test
    void aConnectionFailureInAHandlerIsThrownAndUsesNoAttempt() {
        for (ForumException.Kind kind : List.of(ForumException.Kind.UNREACHABLE, ForumException.Kind.KEY_REJECTED)) {
            JobDispatcher dispatcher = dispatcher("resync", (job, deadline) -> {
                throw new ForumException(kind, kind.name());
            });

            ForumException thrown = Assertions.assertThrows(ForumException.class,
                    () -> dispatcher.dispatch(job(12, "resync"), DEADLINE));

            Assertions.assertEquals(kind, thrown.kind());
        }
        Assertions.assertTrue(this.forum.failed.isEmpty(), "an outage is not the job's fault");
        Assertions.assertTrue(this.forum.completed.isEmpty());
    }

    @Test
    void aServerErrorInAHandlerFailsThatJob() {
        // It may come from this one record, so it counts against the job, which is set aside after 10 attempts.
        JobDispatcher dispatcher = dispatcher("resync", (job, deadline) -> {
            throw new ForumException(ForumException.Kind.SERVER_ERROR, "The forum had an error: HTTP 500");
        });

        dispatcher.dispatch(job(12, "resync"), DEADLINE);

        Assertions.assertEquals(Map.of(12L, "The forum had an error: HTTP 500"), this.forum.failed);
    }

    @Test
    void aServerErrorAcrossTheForumIsThrownWhenFailingTheJobSoNoAttemptIsUsed() {
        this.forum.failReply = FakeForumApi.failingCall(ForumException.Kind.SERVER_ERROR);
        JobDispatcher dispatcher = dispatcher("resync", (job, deadline) -> {
            throw new ForumException(ForumException.Kind.SERVER_ERROR, "HTTP 500");
        });

        ForumException thrown = Assertions.assertThrows(ForumException.class,
                () -> dispatcher.dispatch(job(12, "resync"), DEADLINE));

        Assertions.assertEquals(ForumException.Kind.SERVER_ERROR, thrown.kind());
        Assertions.assertTrue(this.forum.failed.isEmpty());
    }

    @Test
    void aBadResponseInAHandlerFailsTheJob() {
        JobDispatcher dispatcher = dispatcher("resync", (job, deadline) -> {
            throw new ForumException(ForumException.Kind.BAD_RESPONSE, "not linked");
        });

        dispatcher.dispatch(job(12, "resync"), DEADLINE);

        Assertions.assertEquals(Map.of(12L, "not linked"), this.forum.failed);
    }

    @Test
    void aPermissionPluginOutageInAHandlerIsThrownAndUsesNoAttempt() {
        JobDispatcher dispatcher = dispatcher("resync", (job, deadline) -> {
            throw new GroupSource.Unavailable("storage timed out", new IllegalStateException());
        });

        Assertions.assertThrows(GroupSource.Unavailable.class, () -> dispatcher.dispatch(job(12, "resync"), DEADLINE));

        Assertions.assertTrue(this.forum.failed.isEmpty());
        Assertions.assertTrue(this.forum.completed.isEmpty());
    }

    @Test
    void aReportThatCantReachTheForumAfterTheWorkRanIsOwedAndSentNextTime() {
        this.forum.completeReply = FakeForumApi.failingCall(ForumException.Kind.UNREACHABLE);

        Assertions.assertThrows(ForumException.class, () -> this.counting.dispatch(job(12, "linked"), DEADLINE));
        Assertions.assertTrue(this.forum.completed.isEmpty());

        this.forum.completeReply = () -> { };
        this.counting.sendOwedReports(LIMIT);
        this.counting.sendOwedReports(LIMIT);

        Assertions.assertEquals(List.of(12L), this.forum.completed, "sent once, then cleared");
        Assertions.assertEquals(1, this.runs);
    }

    @Test
    void anOwedJobClaimedAgainIsReportedWithoutRunningAgain() {
        this.forum.completeReply = FakeForumApi.failingCall(ForumException.Kind.UNREACHABLE);
        Assertions.assertThrows(ForumException.class, () -> this.counting.dispatch(job(12, "linked"), DEADLINE));

        this.forum.completeReply = () -> { };
        this.counting.dispatch(job(12, "linked"), DEADLINE);

        Assertions.assertEquals(1, this.runs, "the on-link commands must not run twice");
        Assertions.assertEquals(List.of(12L), this.forum.completed);
    }

    @Test
    void anOwedReportOutlastsSeveralOutages() {
        this.forum.completeReply = FakeForumApi.failingCall(ForumException.Kind.UNREACHABLE);
        Assertions.assertThrows(ForumException.class, () -> this.counting.dispatch(job(12, "linked"), DEADLINE));

        Assertions.assertThrows(ForumException.class, () -> this.counting.sendOwedReports(LIMIT));
        Assertions.assertThrows(ForumException.class, () -> this.counting.sendOwedReports(LIMIT));
        this.forum.completeReply = () -> { };
        this.counting.sendOwedReports(LIMIT);

        Assertions.assertEquals(List.of(12L), this.forum.completed);
    }

    @Test
    void aServerErrorOnTheReportKeepsItOwedWithoutStoppingTheCycle() {
        // It may be about this one job, so it must not hold up every other job and report.
        this.forum.completeReply = FakeForumApi.failingCall(ForumException.Kind.SERVER_ERROR);

        this.counting.dispatch(job(12, "linked"), DEADLINE);
        this.counting.sendOwedReports(LIMIT);
        this.forum.completeReply = () -> { };
        this.counting.sendOwedReports(LIMIT);

        Assertions.assertEquals(List.of(12L), this.forum.completed);
        Assertions.assertEquals(1, this.runs);
    }

    @Test
    void aReportTheForumTurnsDownStaysOwedWithOneWarning() {
        // A later report always ends it: the forum deletes the job or says another server holds it.
        this.forum.completeReply = FakeForumApi.failingCall(ForumException.Kind.BAD_RESPONSE);

        this.counting.dispatch(job(12, "linked"), DEADLINE);
        this.counting.sendOwedReports(LIMIT);
        this.forum.completeReply = () -> { };
        this.counting.sendOwedReports(LIMIT);

        Assertions.assertEquals(List.of(12L), this.forum.completed);
        Assertions.assertEquals(1, this.log.count(Level.WARNING), "one warning, not one per cycle");
    }

    @Test
    void eachRoundSendsAtMostTheLimitOldestFirstAndOneThatFailsAgainGoesToTheBack() {
        int[] tried = {0};
        boolean[] failing = {true};
        this.forum.completeReply = () -> {
            tried[0]++;
            if (failing[0]) {
                throw new ForumException(ForumException.Kind.BAD_RESPONSE, "400");
            }
        };
        for (long id = 1; id <= 5; id++) {
            this.counting.dispatch(job(id, "linked"), DEADLINE);
        }
        Assertions.assertEquals(5, this.counting.owedCount());

        tried[0] = 0;
        this.counting.sendOwedReports(2);
        Assertions.assertEquals(2, tried[0], "no more than the limit");

        failing[0] = false;
        this.counting.sendOwedReports(2);
        Assertions.assertEquals(List.of(3L, 4L), this.forum.completed, "the two that failed again went to the back");
        this.counting.sendOwedReports(2);
        this.counting.sendOwedReports(2);

        Assertions.assertEquals(List.of(3L, 4L, 5L, 1L, 2L), this.forum.completed);
        Assertions.assertEquals(0, this.counting.owedCount());
        Assertions.assertEquals(5, this.log.count(Level.WARNING), "one warning per job, not one per round");
    }

    @Test
    void aServerErrorEndsTheRoundAndThatReportGoesToTheBack() {
        this.forum.completeReply = FakeForumApi.failingCall(ForumException.Kind.SERVER_ERROR);
        for (long id = 1; id <= 3; id++) {
            this.counting.dispatch(job(id, "linked"), DEADLINE);
        }
        int[] tried = {0};
        this.forum.completeReply = () -> {
            tried[0]++;
            throw new ForumException(ForumException.Kind.SERVER_ERROR, "500");
        };

        this.counting.sendOwedReports(LIMIT);
        Assertions.assertEquals(1, tried[0], "if the whole forum is failing, one request is enough");

        this.forum.completeReply = () -> { };
        this.counting.sendOwedReports(1);
        Assertions.assertEquals(List.of(2L), this.forum.completed);
    }

    @Test
    void anOwedReportThatCantReachTheForumKeepsItsPlace() {
        this.forum.completeReply = FakeForumApi.failingCall(ForumException.Kind.SERVER_ERROR);
        this.counting.dispatch(job(1, "linked"), DEADLINE);
        this.counting.dispatch(job(2, "linked"), DEADLINE);

        this.forum.completeReply = FakeForumApi.failingCall(ForumException.Kind.UNREACHABLE);
        Assertions.assertThrows(ForumException.class, () -> this.counting.sendOwedReports(1));
        this.forum.completeReply = () -> { };
        this.counting.sendOwedReports(1);

        Assertions.assertEquals(List.of(1L), this.forum.completed, "the oldest still goes first");
    }

    @Test
    void anUnknownTypeIsFailedWithoutAHandler() {
        JobDispatcher dispatcher = dispatcher();

        dispatcher.dispatch(job(13, "renamed"), DEADLINE);

        Assertions.assertEquals(Map.of(13L, "Unknown job type: renamed"), this.forum.failed);
    }

    private @NotNull JobDispatcher dispatcher(@NotNull String type, @NotNull JobHandler handler) {
        return new JobDispatcher(this.forum, Map.of(type, handler), this.log.logger);
    }

    private @NotNull JobDispatcher dispatcher() {
        return new JobDispatcher(this.forum, Map.of(), this.log.logger);
    }

    private static @NotNull Job job(long id, @NotNull String type) {
        return new Job(id, type, UUID.randomUUID(), "Notch", new JsonObject());
    }
}
