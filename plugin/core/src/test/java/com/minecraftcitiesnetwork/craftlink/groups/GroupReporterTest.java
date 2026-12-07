package com.minecraftcitiesnetwork.craftlink.groups;

import com.google.gson.JsonObject;
import com.minecraftcitiesnetwork.craftlink.FakeForumApi;
import com.minecraftcitiesnetwork.craftlink.RecordingLog;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.GroupReport;
import com.minecraftcitiesnetwork.craftlink.forum.GroupResult;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import com.minecraftcitiesnetwork.craftlink.job.JobOutcome;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.logging.Level;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class GroupReporterTest {

    private static final UUID NOTCH = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");
    private static final UUID JEB = UUID.fromString("853c80ef-3c37-49fd-aa49-938b674adae6");

    private static final UUID ALEX = UUID.fromString("ec561538-f3fd-461d-aff5-086b22154bce");
    private static final BooleanSupplier KEEP_GOING = () -> false;
    private static final BooleanSupplier MAY_START = () -> true;

    private final FakeForumApi forum = new FakeForumApi();
    private final RecordingLog log = new RecordingLog();
    private final Map<UUID, PlayerGroups> players = Map.of(
            NOTCH, new PlayerGroups(Set.of("vip"), Set.of("donor")),
            JEB, new PlayerGroups(Set.of("default"), Set.of()),
            ALEX, new PlayerGroups(Set.of(), Set.of()));
    private final GroupSource source = this.players::get;
    private final GroupReporter reporter = new GroupReporter(this.forum, this.source, this.log.logger);

    private GroupReporter reporterWhoseSourceThrows(RuntimeException failure) {
        return new GroupReporter(this.forum, player -> {
            throw failure;
        }, this.log.logger);
    }

    @Test
    void severalChangesToOnePlayerSendOneReport() {
        this.reporter.mark(NOTCH, "Notch");
        this.reporter.mark(NOTCH, null);
        this.reporter.mark(NOTCH, null);

        this.reporter.flush(KEEP_GOING);

        Assertions.assertEquals(List.of(NOTCH + " Notch [vip] [donor]"), this.forum.reports);
    }

    @Test
    void aFlushReportsAtMostTheLimitAndLeavesTheRestForTheNext() {
        GroupReporter everyone = new GroupReporter(this.forum,
                player -> new PlayerGroups(Set.of("default"), Set.of()),
                this.log.logger);
        for (int i = 0; i < GroupReporter.FLUSH_LIMIT + 5; i++) {
            everyone.mark(UUID.randomUUID(), null);
        }

        everyone.flush(KEEP_GOING);
        Assertions.assertEquals(GroupReporter.FLUSH_LIMIT, this.forum.reports.size());
        Assertions.assertEquals(1, this.forum.groupBatches, "in one request");

        everyone.flush(KEEP_GOING);
        Assertions.assertEquals(GroupReporter.FLUSH_LIMIT + 5, this.forum.reports.size());
    }

    @Test
    void aStopBeforeTheFlushSendsNothingAndLeavesEveryoneMarked() {
        this.reporter.mark(NOTCH, "Notch");

        this.reporter.flush(() -> true);
        Assertions.assertTrue(this.forum.reports.isEmpty());

        this.reporter.flush(KEEP_GOING);
        Assertions.assertEquals(1, this.forum.reports.size());
    }

    @Test
    void aPlayerMarkedWithoutANameIsReportedWithoutOne() {
        this.reporter.mark(JEB, null);

        this.reporter.flush(KEEP_GOING);

        Assertions.assertEquals(List.of(JEB + " null [default] []"), this.forum.reports);
    }

    @Test
    void eachMarkedPlayerIsReportedOnceAndThenUnmarked() {
        this.reporter.mark(NOTCH, "Notch");
        this.reporter.mark(JEB, null);

        this.reporter.flush(KEEP_GOING);
        this.reporter.flush(KEEP_GOING);

        Assertions.assertEquals(2, this.forum.reports.size());
        Assertions.assertEquals(1, this.forum.groupBatches);
    }

    @Test
    void aForumFailureIsThrownAndKeepsEveryoneMarked() {
        for (ForumException.Kind kind : List.of(ForumException.Kind.UNREACHABLE, ForumException.Kind.SERVER_ERROR)) {
            this.forum.groupReply = FakeForumApi.failingCall(kind);
            this.reporter.mark(NOTCH, "Notch");
            this.reporter.mark(JEB, null);

            // Thrown, so the poller backs off. A whole batch failing is the forum failing, not one player's record.
            for (int i = 0; i <= GroupReporter.SERVER_ERROR_TRIES; i++) {
                Assertions.assertThrows(ForumException.class, () -> this.reporter.flush(KEEP_GOING));
            }

            this.forum.groupReply = () -> { };
            this.reporter.flush(KEEP_GOING);
        }

        Assertions.assertEquals(4, this.forum.reports.size(), "nobody was dropped");
        Assertions.assertTrue(this.forum.reports.contains(NOTCH + " Notch [vip] [donor]"));
        Assertions.assertEquals(0, this.log.count(Level.WARNING));
    }

    @Test
    void aPlayerTheForumCouldNotStoreIsTriedAgainNextTimeWithoutAWarning() {
        this.forum.groupResults = failingFor(NOTCH, GroupResult.STORE_FAILED);
        this.reporter.mark(NOTCH, "Notch");
        this.reporter.mark(JEB, null);

        this.reporter.flush(KEEP_GOING);
        Assertions.assertEquals(0, this.log.count(Level.WARNING), "one server error may be a blip");

        this.forum.groupResults = report -> GroupResult.TAKEN;
        this.reporter.flush(KEEP_GOING);

        Assertions.assertEquals(List.of(NOTCH + " Notch [vip] [donor]", JEB + " null [default] []", NOTCH + " Notch [vip] [donor]"),
                this.forum.reports, "tried again with the name it was marked with, and Jeb was not held up");
    }

    @Test
    void aPlayerTheForumCouldNotStoreThreeTimesInARowIsDroppedWithOneWarning() {
        this.forum.groupResults = failingFor(NOTCH, GroupResult.STORE_FAILED);
        this.reporter.mark(NOTCH, "Notch");

        flushTimes(GroupReporter.SERVER_ERROR_TRIES + 2);

        Assertions.assertEquals(GroupReporter.SERVER_ERROR_TRIES, this.forum.reports.size());
        Assertions.assertEquals(1, this.log.count(Level.WARNING));
    }

    private void flushTimes(int times) {
        for (int i = 0; i < times; i++) {
            this.reporter.flush(KEEP_GOING);
        }
    }

    @Test
    void aNewChangeStartsTheServerErrorCountAfresh() {
        this.forum.groupResults = failingFor(NOTCH, GroupResult.STORE_FAILED);
        this.reporter.mark(NOTCH, "Notch");
        flushTimes(GroupReporter.SERVER_ERROR_TRIES - 1);

        this.reporter.mark(NOTCH, null);
        flushTimes(GroupReporter.SERVER_ERROR_TRIES - 1);

        Assertions.assertEquals(0, this.log.count(Level.WARNING), "not dropped yet");
        this.forum.groupResults = report -> GroupResult.TAKEN;
        this.reporter.flush(KEEP_GOING);
        Assertions.assertEquals(2 * GroupReporter.SERVER_ERROR_TRIES - 1, this.forum.reports.size());
    }

    @Test
    void aSuccessfulReportStartsTheServerErrorCountAfresh() {
        this.reporter.mark(NOTCH, "Notch");
        this.forum.groupResults = failingFor(NOTCH, GroupResult.STORE_FAILED);
        flushTimes(GroupReporter.SERVER_ERROR_TRIES - 1);
        this.forum.groupResults = report -> GroupResult.TAKEN;
        this.reporter.flush(KEEP_GOING);

        this.reporter.mark(NOTCH, null);
        this.forum.groupResults = failingFor(NOTCH, GroupResult.STORE_FAILED);
        this.reporter.flush(KEEP_GOING);

        Assertions.assertEquals(0, this.log.count(Level.WARNING));
    }

    @Test
    void aNameFromTheEarlierMarkIsKeptWhenAServerErrorMeetsANewerMarkWithoutOne() {
        this.reporter.mark(NOTCH, "Notch");
        // The player's groups change again while the report is on its way.
        this.forum.groupReply = () -> this.reporter.mark(NOTCH, null);
        this.forum.groupResults = failingFor(NOTCH, GroupResult.STORE_FAILED);
        this.reporter.flush(KEEP_GOING);

        this.forum.groupReply = () -> { };
        this.forum.groupResults = report -> GroupResult.TAKEN;
        this.reporter.flush(KEEP_GOING);

        Assertions.assertEquals(NOTCH + " Notch [vip] [donor]", this.forum.reports.getLast());
    }

    @Test
    void aNameMarkedWhileAFailedReportWasInFlightIsKept() {
        this.reporter.mark(NOTCH, "OldName");
        this.forum.groupReply = () -> {
            // The player rejoins under a new name while the report is on its way.
            this.reporter.mark(NOTCH, "NewName");
            throw new ForumException(ForumException.Kind.UNREACHABLE, "down");
        };
        Assertions.assertThrows(ForumException.class, () -> this.reporter.flush(KEEP_GOING));

        this.forum.groupReply = () -> { };
        this.reporter.flush(KEEP_GOING);

        Assertions.assertEquals(NOTCH + " NewName [vip] [donor]", this.forum.reports.getLast());
    }

    @Test
    void aReportTheForumTurnsDownDropsOnlyThatPlayerWithAWarning() {
        this.forum.groupResults = failingFor(NOTCH, GroupResult.refused("craftlink_invalid_groups"));
        this.reporter.mark(NOTCH, "Notch");
        this.reporter.mark(JEB, null);

        this.reporter.flush(KEEP_GOING);
        this.reporter.flush(KEEP_GOING);

        Assertions.assertEquals(2, this.forum.reports.size(), "neither is sent again");
        Assertions.assertEquals(1, this.log.count(Level.WARNING));
    }

    @Test
    void aReportThatWasNotSentStaysMarkedWithoutATry() {
        this.forum.groupResults = failingFor(NOTCH, GroupResult.NOT_SENT);
        this.reporter.mark(NOTCH, "Notch");
        flushTimes(GroupReporter.SERVER_ERROR_TRIES + 1);

        this.forum.groupResults = report -> GroupResult.TAKEN;
        this.reporter.flush(KEEP_GOING);

        Assertions.assertEquals(GroupReporter.SERVER_ERROR_TRIES + 2, this.forum.reports.size());
        Assertions.assertEquals(0, this.log.count(Level.WARNING));
    }

    @Test
    void aFailureAboutOnePlayerDropsOnlyThemWithAWarning() {
        GroupReporter oneFails = new GroupReporter(this.forum, player -> {
            if (player.equals(NOTCH)) {
                throw new IllegalStateException("bad player data");
            }
            return this.players.get(player);
        }, this.log.logger);
        oneFails.mark(NOTCH, "Notch");
        oneFails.mark(JEB, null);

        oneFails.flush(KEEP_GOING);
        oneFails.flush(KEEP_GOING);

        Assertions.assertEquals(List.of(JEB + " null [default] []"), this.forum.reports);
        Assertions.assertEquals(1, this.log.count(Level.WARNING));
    }

    @Test
    void aDroppedPlayerStaysDroppedWhenTheRequestThenFails() {
        GroupReporter oneFails = new GroupReporter(this.forum, player -> {
            if (player.equals(NOTCH)) {
                throw new IllegalStateException("bad player data");
            }
            return this.players.get(player);
        }, this.log.logger);
        oneFails.mark(NOTCH, "Notch");
        oneFails.mark(JEB, null);
        this.forum.groupReply = FakeForumApi.failingCall(ForumException.Kind.UNREACHABLE);
        Assertions.assertThrows(ForumException.class, () -> oneFails.flush(KEEP_GOING));

        this.forum.groupReply = () -> { };
        oneFails.flush(KEEP_GOING);

        Assertions.assertEquals(List.of(JEB + " null [default] []"), this.forum.reports);
        Assertions.assertEquals(1, this.log.count(Level.WARNING), "Notch was dropped once, not tried again");
    }

    @Test
    void anUnavailableSourceIsThrownAndKeepsEveryoneMarked() {
        boolean[] down = {true};
        GroupReporter reporter = new GroupReporter(this.forum, player -> {
            if (down[0]) {
                throw new GroupSource.Unavailable("storage down", new IllegalStateException());
            }
            return this.players.get(player);
        }, this.log.logger);
        reporter.mark(NOTCH, "Notch");
        reporter.mark(JEB, null);

        // Thrown, so the poller logs the outage once and starts no more jobs.
        Assertions.assertThrows(GroupSource.Unavailable.class, () -> reporter.flush(KEEP_GOING));
        Assertions.assertTrue(this.forum.reports.isEmpty());
        Assertions.assertEquals(0, this.log.count(Level.WARNING), "the poller logs it, not each flush");

        down[0] = false;
        reporter.flush(KEEP_GOING);
        Assertions.assertEquals(2, this.forum.reports.size(), "nobody's mark was lost");
    }

    @Test
    void resyncJobsAreReportedInOneRequestWithoutNames() {
        List<JobOutcome> outcomes = this.reporter.resync(List.of(resyncJob(1, NOTCH), resyncJob(2, JEB)), MAY_START);

        Assertions.assertEquals(List.of(JobOutcome.DONE, JobOutcome.DONE), outcomes);
        Assertions.assertEquals(List.of(NOTCH + " null [vip] [donor]", JEB + " null [default] []"), this.forum.reports);
        Assertions.assertEquals(1, this.forum.groupBatches);
    }

    @Test
    void eachResyncJobGetsItsPlayersOutcome() {
        Map<UUID, GroupResult> results = Map.of(NOTCH, GroupResult.refused("craftlink_invalid_groups"), JEB, GroupResult.STORE_FAILED, ALEX, GroupResult.NOT_SENT);
        this.forum.groupResults = report -> results.get(report.player());

        List<JobOutcome> outcomes = this.reporter.resync(List.of(resyncJob(1, NOTCH), resyncJob(2, JEB), resyncJob(3, ALEX)), MAY_START);

        Assertions.assertInstanceOf(JobOutcome.Failed.class, outcomes.get(0));
        Assertions.assertTrue(((JobOutcome.Failed) outcomes.get(0)).reason().contains("craftlink_invalid_groups"));
        Assertions.assertInstanceOf(JobOutcome.Failed.class, outcomes.get(1), "counts against the job, up to the forum's limit");
        Assertions.assertEquals(JobOutcome.LEFT, outcomes.get(2), "not sent, so nothing to count");
    }

    @Test
    void aResyncWhosePlayerCantBeLoadedFailsAndTheOthersAreStillSent() {
        GroupReporter oneFails = new GroupReporter(this.forum, player -> {
            if (player.equals(NOTCH)) {
                throw new IllegalStateException("bad player data");
            }
            return this.players.get(player);
        }, this.log.logger);

        List<JobOutcome> outcomes = oneFails.resync(List.of(resyncJob(1, NOTCH), resyncJob(2, JEB)), MAY_START);

        Assertions.assertEquals(List.of(JobOutcome.failed("bad player data"), JobOutcome.DONE), outcomes);
        Assertions.assertEquals(List.of(JEB + " null [default] []"), this.forum.reports);
    }

    @Test
    void resyncJobsNotStartedBeforeTheLeaseRunsOutAreLeft() {
        int[] asked = {0};
        List<JobOutcome> outcomes = this.reporter.resync(List.of(resyncJob(1, NOTCH), resyncJob(2, JEB)), () -> asked[0]++ == 0);

        Assertions.assertEquals(List.of(JobOutcome.DONE, JobOutcome.LEFT), outcomes);
        Assertions.assertEquals(List.of(NOTCH + " null [vip] [donor]"), this.forum.reports);
    }

    @Test
    void aResyncThatMeetsAnOutageOrAWholeBatchFailureThrows() {
        Assertions.assertThrows(GroupSource.Unavailable.class, () -> new GroupReporter(this.forum, player -> {
            throw new GroupSource.Unavailable("storage down", new IllegalStateException());
        }, this.log.logger).resync(List.of(resyncJob(1, NOTCH)), MAY_START));

        for (ForumException.Kind kind : List.of(ForumException.Kind.UNREACHABLE, ForumException.Kind.SERVER_ERROR)) {
            this.forum.groupReply = FakeForumApi.failingCall(kind);
            Assertions.assertThrows(ForumException.class, () -> this.reporter.resync(List.of(resyncJob(1, NOTCH)), MAY_START));
        }
    }

    private static Function<GroupReport, GroupResult> failingFor(UUID player, GroupResult result) {
        return report -> report.player().equals(player) ? result : GroupResult.TAKEN;
    }

    private static Job resyncJob(long id, UUID player) {
        return new Job(id, "resync", player, "ignored", new JsonObject());
    }
}
