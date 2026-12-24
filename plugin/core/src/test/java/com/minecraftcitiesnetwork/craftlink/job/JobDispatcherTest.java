package com.minecraftcitiesnetwork.craftlink.job;

import com.google.gson.JsonObject;
import com.minecraftcitiesnetwork.craftlink.FakeForumApi;
import com.minecraftcitiesnetwork.craftlink.RecordingLog;
import com.minecraftcitiesnetwork.craftlink.Stopping;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import com.minecraftcitiesnetwork.craftlink.groups.GroupSource;
import com.minecraftcitiesnetwork.craftlink.punishment.ActionAnswer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.logging.Level;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class JobDispatcherTest {

    private static final Instant DEADLINE = Instant.parse("2026-12-01T12:00:50Z");
    private static final BooleanSupplier ALWAYS = () -> true;
    private static final int LIMIT = 50;

    private final FakeForumApi forum = new FakeForumApi();
    private final RecordingLog log = new RecordingLog();
    private int runs;
    private final List<Long> actionsRun = new ArrayList<>();
    private final JobDispatcher counting = dispatcher("linked", (job, deadline) -> this.runs++);

    @Test
    void theJobsOfABatchAreReportedDoneInOneRequest() {
        this.counting.run(List.of(job(1, "linked"), job(2, "linked"), job(3, "linked")), DEADLINE, ALWAYS, ALWAYS);

        Assertions.assertEquals(List.of(1L, 2L, 3L), this.forum.completed);
        Assertions.assertEquals(1, this.forum.completeBatches);
        Assertions.assertTrue(this.forum.failed.isEmpty());
    }

    @Test
    void aBatchWithNothingDoneSendsNoReport() {
        this.counting.run(List.of(), DEADLINE, ALWAYS, ALWAYS);

        Assertions.assertEquals(0, this.forum.completeBatches);
    }

    @Test
    void theHandlerGetsTheJobsDeadline() {
        Instant[] seen = new Instant[1];
        JobDispatcher dispatcher = dispatcher("linked", (job, deadline) -> seen[0] = deadline);

        dispatcher.run(List.of(job(12, "linked")), DEADLINE, ALWAYS, ALWAYS);

        Assertions.assertEquals(DEADLINE, seen[0]);
    }

    @Test
    void noJobStartsOnceTheBatchMayNotStartMore() {
        // Out of lease, or stopping: the rest come back when the lease runs out.
        int[] asked = {0};

        this.counting.run(List.of(job(1, "linked"), job(2, "linked")), DEADLINE, () -> asked[0]++ == 0, ALWAYS);

        Assertions.assertEquals(1, this.runs);
        Assertions.assertEquals(List.of(1L), this.forum.completed);
    }

    @Test
    void aHandlerFailureIsReportedWithItsMessage() {
        JobDispatcher dispatcher = dispatcher("linked", (job, deadline) -> {
            throw new IllegalStateException("no forum user");
        });

        dispatcher.run(List.of(job(12, "linked")), DEADLINE, ALWAYS, ALWAYS);

        Assertions.assertEquals(Map.of(12L, "no forum user"), this.forum.failed);
        Assertions.assertTrue(this.forum.completed.isEmpty());
    }

    @Test
    void aFailureWithoutAMessageIsReportedByItsType() {
        JobDispatcher dispatcher = dispatcher("linked", (job, deadline) -> {
            throw new NullPointerException();
        });

        dispatcher.run(List.of(job(12, "linked")), DEADLINE, ALWAYS, ALWAYS);

        Assertions.assertEquals(Map.of(12L, "NullPointerException"), this.forum.failed);
    }

    @Test
    void stoppingIsNeitherCompletedNorFailedButJobsDoneBeforeItAreReported() {
        JobDispatcher dispatcher = dispatcher("linked", (job, deadline) -> {
            if (job.id() == 2) {
                throw Stopping.now();
            }
        });

        Assertions.assertThrows(CancellationException.class,
                () -> dispatcher.run(List.of(job(1, "linked"), job(2, "linked")), DEADLINE, ALWAYS, ALWAYS));

        Assertions.assertEquals(List.of(1L), this.forum.completed);
        Assertions.assertTrue(this.forum.failed.isEmpty());
    }

    @Test
    void aConnectionFailureInAHandlerIsThrownAndUsesNoAttempt() {
        for (ForumException.Kind kind : List.of(ForumException.Kind.UNREACHABLE, ForumException.Kind.KEY_REJECTED)) {
            JobDispatcher dispatcher = dispatcher("linked", (job, deadline) -> {
                throw new ForumException(kind, kind.name());
            });

            ForumException thrown = Assertions.assertThrows(ForumException.class,
                    () -> dispatcher.run(List.of(job(12, "linked")), DEADLINE, ALWAYS, ALWAYS));

            Assertions.assertEquals(kind, thrown.kind());
        }
        Assertions.assertTrue(this.forum.failed.isEmpty(), "an outage is not the job's fault");
        Assertions.assertTrue(this.forum.completed.isEmpty());
    }

    @Test
    void aServerErrorInAHandlerFailsThatJob() {
        // It may come from this one record, so it counts against the job, which is set aside after 10 attempts.
        JobDispatcher dispatcher = dispatcher("linked", (job, deadline) -> {
            throw new ForumException(ForumException.Kind.SERVER_ERROR, "The forum had an error: HTTP 500");
        });

        dispatcher.run(List.of(job(12, "linked")), DEADLINE, ALWAYS, ALWAYS);

        Assertions.assertEquals(Map.of(12L, "The forum had an error: HTTP 500"), this.forum.failed);
    }

    @Test
    void aServerErrorAcrossTheForumIsThrownWhenFailingTheJobSoNoAttemptIsUsed() {
        this.forum.failReply = FakeForumApi.failingCall(ForumException.Kind.SERVER_ERROR);
        JobDispatcher dispatcher = dispatcher("linked", (job, deadline) -> {
            throw new ForumException(ForumException.Kind.SERVER_ERROR, "HTTP 500");
        });

        ForumException thrown = Assertions.assertThrows(ForumException.class,
                () -> dispatcher.run(List.of(job(12, "linked")), DEADLINE, ALWAYS, ALWAYS));

        Assertions.assertEquals(ForumException.Kind.SERVER_ERROR, thrown.kind());
        Assertions.assertTrue(this.forum.failed.isEmpty());
    }

    @Test
    void aPermissionPluginOutageInAHandlerIsThrownAndJobsDoneBeforeItAreReported() {
        JobDispatcher dispatcher = dispatcher("linked", (job, deadline) -> {
            if (job.id() == 2) {
                throw new GroupSource.Unavailable("storage timed out", new IllegalStateException());
            }
        });

        Assertions.assertThrows(GroupSource.Unavailable.class,
                () -> dispatcher.run(List.of(job(1, "linked"), job(2, "linked"), job(3, "linked")), DEADLINE, ALWAYS, ALWAYS));

        Assertions.assertTrue(this.forum.failed.isEmpty());
        Assertions.assertEquals(List.of(1L), this.forum.completed, "job 3 is not started");
    }

    @Test
    void jobsOfABatchTypeGoToTheirHandlerTogetherAndEachGetsItsOutcome() {
        List<List<Long>> handed = new ArrayList<>();
        BatchJobHandler resync = (jobs, mayStart) -> {
            handed.add(jobs.stream().map(Job::id).toList());
            return List.of(JobOutcome.DONE, JobOutcome.failed("refused"), JobOutcome.LEFT);
        };
        JobDispatcher dispatcher = new JobDispatcher(this.forum, Map.of("linked", (job, deadline) -> this.runs++),
                Map.of("resync", resync), this.log.logger);

        dispatcher.run(List.of(job(1, "resync"), job(2, "linked"), job(3, "resync"), job(4, "resync")), DEADLINE, ALWAYS, ALWAYS);

        Assertions.assertEquals(List.of(List.of(1L, 3L, 4L)), handed);
        Assertions.assertEquals(List.of(2L, 1L), this.forum.completed);
        Assertions.assertEquals(1, this.forum.completeBatches);
        Assertions.assertEquals(Map.of(3L, "refused"), this.forum.failed);
    }

    @Test
    void anOutageInABatchHandlerLeavesItsJobsAndTheOthersAreStillReported() {
        BatchJobHandler resync = (jobs, mayStart) -> {
            throw new ForumException(ForumException.Kind.UNREACHABLE, "down");
        };
        JobDispatcher dispatcher = new JobDispatcher(this.forum, Map.of("linked", (job, deadline) -> { }),
                Map.of("resync", resync), this.log.logger);

        Assertions.assertThrows(ForumException.class,
                () -> dispatcher.run(List.of(job(1, "resync"), job(2, "linked")), DEADLINE, ALWAYS, ALWAYS));

        Assertions.assertEquals(List.of(2L), this.forum.completed);
        Assertions.assertTrue(this.forum.failed.isEmpty());
    }

    @Test
    void aReportThatCantReachTheForumAfterTheWorkRanIsOwedAndSentNextTime() {
        this.forum.completeReply = FakeForumApi.failingCall(ForumException.Kind.UNREACHABLE);

        Assertions.assertThrows(ForumException.class, () -> this.counting.run(List.of(job(12, "linked")), DEADLINE, ALWAYS, ALWAYS));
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
        Assertions.assertThrows(ForumException.class, () -> this.counting.run(List.of(job(12, "linked")), DEADLINE, ALWAYS, ALWAYS));

        this.forum.completeReply = () -> { };
        this.counting.run(List.of(job(12, "linked")), DEADLINE, ALWAYS, ALWAYS);

        Assertions.assertEquals(1, this.runs, "the on-link commands must not run twice");
        Assertions.assertEquals(List.of(12L), this.forum.completed);
        Assertions.assertEquals(0, this.counting.owedCount());
    }

    @Test
    void anOwedReportOutlastsSeveralOutages() {
        this.forum.completeReply = FakeForumApi.failingCall(ForumException.Kind.UNREACHABLE);
        Assertions.assertThrows(ForumException.class, () -> this.counting.run(List.of(job(12, "linked")), DEADLINE, ALWAYS, ALWAYS));

        Assertions.assertThrows(ForumException.class, () -> this.counting.sendOwedReports(LIMIT));
        Assertions.assertThrows(ForumException.class, () -> this.counting.sendOwedReports(LIMIT));
        this.forum.completeReply = () -> { };
        this.counting.sendOwedReports(LIMIT);

        Assertions.assertEquals(List.of(12L), this.forum.completed);
    }

    @Test
    void anOwedJobClaimedAgainIsNotWarnedAboutAgain() {
        this.forum.completeReply = FakeForumApi.failingCall(ForumException.Kind.SERVER_ERROR);
        this.counting.run(List.of(job(12, "linked")), DEADLINE, ALWAYS, ALWAYS);
        this.counting.run(List.of(job(12, "linked")), DEADLINE, ALWAYS, ALWAYS);

        Assertions.assertEquals(1, this.runs, "the work ran once");
        Assertions.assertEquals(1, this.log.count(Level.WARNING));
    }

    @Test
    void aReportTheForumTurnsDownStaysOwedWithOneWarningWithoutStoppingTheCycle() {
        for (ForumException.Kind kind : List.of(ForumException.Kind.SERVER_ERROR, ForumException.Kind.BAD_RESPONSE)) {
            this.forum.completeReply = FakeForumApi.failingCall(kind);
            this.counting.run(List.of(job(12, "linked")), DEADLINE, ALWAYS, ALWAYS);
            this.counting.sendOwedReports(LIMIT);
            this.forum.completeReply = () -> { };
            this.counting.sendOwedReports(LIMIT);
        }

        Assertions.assertEquals(List.of(12L, 12L), this.forum.completed);
        Assertions.assertEquals(2, this.log.count(Level.WARNING), "one warning per batch, not one per cycle");
    }

    @Test
    void eachRoundSendsAtMostTheLimitOldestFirstAndAFailedRoundPutsItsOldestAtTheBack() {
        // On a forum without batches, one job's report the forum keeps turning down must not hold up the rest.
        this.forum.completeReply = FakeForumApi.failingCall(ForumException.Kind.BAD_RESPONSE);
        this.counting.run(List.of(job(1, "linked"), job(2, "linked"), job(3, "linked")), DEADLINE, ALWAYS, ALWAYS);

        this.counting.sendOwedReports(2);
        this.forum.completeReply = () -> { };
        this.counting.sendOwedReports(2);
        this.counting.sendOwedReports(2);

        Assertions.assertEquals(List.of(2L, 3L, 1L), this.forum.completed);
        Assertions.assertEquals(0, this.counting.owedCount());
    }

    @Test
    void anOwedReportThatCantReachTheForumKeepsItsPlace() {
        this.forum.completeReply = FakeForumApi.failingCall(ForumException.Kind.BAD_RESPONSE);
        this.counting.run(List.of(job(1, "linked"), job(2, "linked")), DEADLINE, ALWAYS, ALWAYS);

        this.forum.completeReply = FakeForumApi.failingCall(ForumException.Kind.UNREACHABLE);
        Assertions.assertThrows(ForumException.class, () -> this.counting.sendOwedReports(1));
        this.forum.completeReply = () -> { };
        this.counting.sendOwedReports(1);

        Assertions.assertEquals(List.of(1L), this.forum.completed, "the oldest still goes first");
    }

    @Test
    void anUnknownTypeIsFailedWithoutAHandler() {
        JobDispatcher dispatcher = new JobDispatcher(this.forum, Map.of(), Map.of(), this.log.logger);

        dispatcher.run(List.of(job(13, "renamed")), DEADLINE, ALWAYS, ALWAYS);

        Assertions.assertEquals(Map.of(13L, "Unknown job type: renamed"), this.forum.failed);
    }

    @Test
    void anAnswerThatDidNotLandIsSentAgainWhole() {
        ActionAnswer answer = new ActionAnswer(ActionAnswer.Code.DONE, null, Set.of(ActionAnswer.Warning.GROUP_NOT_REMOVED), null);
        JobDispatcher dispatcher = withActions(job -> new JobOutcome.Answered(answer));
        this.forum.answerGate = id -> FakeForumApi.failingCall(ForumException.Kind.UNREACHABLE).run();
        Assertions.assertThrows(ForumException.class, () -> dispatcher.run(List.of(job(9, "punishment_action")), DEADLINE, ALWAYS, ALWAYS));
        Assertions.assertEquals(1, dispatcher.owedCount());

        this.forum.answerGate = id -> { };
        dispatcher.sendOwedReports(LIMIT);
        dispatcher.sendOwedReports(LIMIT);

        Assertions.assertEquals(List.of(Map.entry(9L, answer)), this.forum.answers, "sent once, then cleared");
        Assertions.assertEquals(List.of(), this.forum.completed);
        Assertions.assertEquals(0, dispatcher.owedCount());
    }

    @Test
    void anOwedActionIsNotRunAgain() {
        JobDispatcher dispatcher = withActions(job -> answer());
        this.forum.answerGate = id -> FakeForumApi.failingCall(ForumException.Kind.SERVER_ERROR).run();
        dispatcher.run(List.of(job(9, "punishment_action")), DEADLINE, ALWAYS, ALWAYS);
        dispatcher.run(List.of(job(9, "punishment_action")), DEADLINE, ALWAYS, ALWAYS);
        this.forum.answerGate = id -> { };
        dispatcher.run(List.of(job(9, "punishment_action")), DEADLINE, ALWAYS, ALWAYS);

        Assertions.assertEquals(List.of(9L), this.actionsRun);
        Assertions.assertEquals(1, this.forum.answers.size());
        Assertions.assertEquals(0, dispatcher.owedCount());
        Assertions.assertEquals(1, this.log.count(Level.WARNING), "one warning when it became owed");
    }

    @Test
    void linkJobsRunWhenAnActionIsLeft() {
        JobDispatcher dispatcher = withActions(job -> JobOutcome.LEFT);

        dispatcher.run(List.of(job(9, "punishment_action"), job(10, "linked")), DEADLINE, ALWAYS, ALWAYS);

        Assertions.assertEquals(1, this.runs);
        Assertions.assertEquals(List.of(10L), this.forum.completed);
        Assertions.assertEquals(List.of(), this.forum.answers);
        Assertions.assertTrue(this.forum.failed.isEmpty());
    }

    @Test
    void anActionStartsOnlyOnceTheOtherJobsAreReportedAndEachIsAnsweredAtOnce() {
        // An action may wait on another plugin for longer than the link jobs' lease.
        List<String> seen = new ArrayList<>();
        JobDispatcher dispatcher = withActions(job -> {
            seen.add(job.id() + ": " + this.forum.completed + " " + this.forum.answers.size());
            return answer();
        });

        dispatcher.run(List.of(job(8, "punishment_action"), job(9, "punishment_action"), job(10, "linked"), job(11, "resync")),
                DEADLINE, ALWAYS, ALWAYS);

        Assertions.assertEquals(List.of("8: [10, 11] 0", "9: [10, 11] 1"), seen);
    }

    @Test
    void anActionThatCantBeReadIsReportedFailed() {
        withActions(job -> JobOutcome.failed("no source")).run(List.of(job(9, "punishment_action")), DEADLINE, ALWAYS, ALWAYS);

        Assertions.assertEquals(Map.of(9L, "no source"), this.forum.failed);
    }

    @Test
    void anAnswerTheForumKeepsTurningDownGoesBehindTheOthers() {
        JobDispatcher dispatcher = withActions(job -> answer());
        this.forum.answerGate = id -> FakeForumApi.failingCall(ForumException.Kind.BAD_RESPONSE).run();
        dispatcher.run(List.of(job(1, "punishment_action"), job(2, "punishment_action"), job(3, "punishment_action")), DEADLINE, ALWAYS, ALWAYS);
        this.forum.answerGate = id -> {
            if (id == 1) {
                FakeForumApi.failingCall(ForumException.Kind.BAD_RESPONSE).run();
            }
        };

        dispatcher.sendOwedReports(1);
        dispatcher.sendOwedReports(1);
        dispatcher.sendOwedReports(1);

        Assertions.assertEquals(List.of(2L, 3L), this.forum.answers.stream().map(Map.Entry::getKey).toList());
        Assertions.assertEquals(1, dispatcher.owedCount());
    }

    @Test
    void anOutageWhileSendingOwedAnswersKeepsThem() {
        JobDispatcher dispatcher = withActions(job -> answer());
        this.forum.answerGate = id -> FakeForumApi.failingCall(ForumException.Kind.BAD_RESPONSE).run();
        dispatcher.run(List.of(job(1, "punishment_action"), job(2, "punishment_action")), DEADLINE, ALWAYS, ALWAYS);
        this.forum.answerGate = id -> FakeForumApi.failingCall(ForumException.Kind.UNREACHABLE).run();

        Assertions.assertThrows(ForumException.class, () -> dispatcher.sendOwedReports(LIMIT));

        Assertions.assertEquals(2, dispatcher.owedCount());
    }

    @Test
    void slowJobsHaveAnEarlierLimitThanTheOthers() {
        JobDispatcher dispatcher = withActions(job -> answer());

        dispatcher.run(List.of(job(9, "punishment_action"), job(10, "linked")), DEADLINE, ALWAYS, () -> false);

        Assertions.assertEquals(1, this.runs);
        Assertions.assertEquals(List.of(), this.actionsRun);
    }

    private static @NotNull JobOutcome answer() {
        return new JobOutcome.Answered(new ActionAnswer(ActionAnswer.Code.ALREADY_LIFTED, null, Set.of(), null));
    }

    /** Link jobs count in {@link #runs}, a resync is done at once, and each action's outcome is given. */
    private @NotNull JobDispatcher withActions(@NotNull Function<Job, JobOutcome> outcome) {
        BatchJobHandler actions = new BatchJobHandler() {
            @Override
            public @NotNull List<JobOutcome> handleAll(@NotNull List<Job> jobs, @NotNull BooleanSupplier mayStart) {
                return jobs.stream().map(job -> {
                    JobDispatcherTest.this.actionsRun.add(job.id());
                    return outcome.apply(job);
                }).toList();
            }

            @Override
            public boolean slow() {
                return true;
            }
        };
        return new JobDispatcher(this.forum, Map.of("linked", (job, deadline) -> this.runs++),
                Map.of("punishment_action", actions, "resync", (jobs, mayStart) -> List.of(JobOutcome.DONE)), this.log.logger);
    }

    private @NotNull JobDispatcher dispatcher(@NotNull String type, @NotNull JobHandler handler) {
        return new JobDispatcher(this.forum, Map.of(type, handler), Map.of(), this.log.logger);
    }

    private static @NotNull Job job(long id, @NotNull String type) {
        return new Job(id, type, UUID.randomUUID(), "Notch", new JsonObject());
    }
}
