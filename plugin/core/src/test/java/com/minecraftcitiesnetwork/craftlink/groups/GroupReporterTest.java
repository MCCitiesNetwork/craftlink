package com.minecraftcitiesnetwork.craftlink.groups;

import com.minecraftcitiesnetwork.craftlink.FakeForumApi;
import com.minecraftcitiesnetwork.craftlink.RecordingLog;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class GroupReporterTest {

    private static final UUID NOTCH = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");
    private static final UUID JEB = UUID.fromString("853c80ef-3c37-49fd-aa49-938b674adae6");

    private static final BooleanSupplier KEEP_GOING = () -> false;

    private final FakeForumApi forum = new FakeForumApi();
    private final RecordingLog log = new RecordingLog();
    private final Map<UUID, PlayerGroups> players = Map.of(
            NOTCH, new PlayerGroups(Set.of("vip"), Set.of("donor")),
            JEB, new PlayerGroups(Set.of("default"), Set.of()));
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

        everyone.flush(KEEP_GOING);
        Assertions.assertEquals(GroupReporter.FLUSH_LIMIT + 5, this.forum.reports.size());
    }

    @Test
    void aStopEndsTheFlushBetweenPlayersAndLeavesTheRestMarked() {
        AtomicBoolean stopping = new AtomicBoolean();
        GroupReporter stoppedAfterOne = new GroupReporter(this.forum, player -> {
            stopping.set(true);
            return this.players.get(player);
        }, this.log.logger);
        stoppedAfterOne.mark(NOTCH, "Notch");
        stoppedAfterOne.mark(JEB, null);

        stoppedAfterOne.flush(stopping::get);
        Assertions.assertEquals(1, this.forum.reports.size());

        stoppedAfterOne.flush(KEEP_GOING);
        Assertions.assertEquals(2, this.forum.reports.size(), "the player not yet reported was still marked");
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
    }

    @Test
    void aForumFailureStopsTheFlushAndKeepsEveryoneMarked() {
        this.forum.groupReply = FakeForumApi.failingCall(ForumException.Kind.UNREACHABLE);
        this.reporter.mark(NOTCH, "Notch");
        this.reporter.mark(JEB, null);

        Assertions.assertThrows(ForumException.class, () -> this.reporter.flush(KEEP_GOING));
        Assertions.assertEquals(1, this.forum.reports.size());

        this.forum.groupReply = () -> { };
        this.reporter.flush(KEEP_GOING);

        Assertions.assertEquals(3, this.forum.reports.size());
        Assertions.assertTrue(this.forum.reports.contains(NOTCH + " Notch [vip] [donor]"));
    }

    @Test
    void aServerErrorEndsTheFlushWithoutThrowingAndThePlayerIsTriedAgainNextTime() {
        this.forum.groupReply = FakeForumApi.failingCall(ForumException.Kind.SERVER_ERROR);
        this.reporter.mark(NOTCH, "Notch");

        this.reporter.flush(KEEP_GOING);
        Assertions.assertEquals(0, this.log.count(Level.WARNING), "one server error may be a blip");

        this.forum.groupReply = () -> { };
        this.reporter.flush(KEEP_GOING);

        Assertions.assertEquals(List.of(NOTCH + " Notch [vip] [donor]", NOTCH + " Notch [vip] [donor]"), this.forum.reports,
                "tried again with the name it was marked with");
    }

    @Test
    void aServerErrorEndsTheFlushSoTheNextPlayerWaits() {
        this.forum.groupReply = FakeForumApi.failingCall(ForumException.Kind.SERVER_ERROR);
        this.reporter.mark(NOTCH, "Notch");
        this.reporter.mark(JEB, null);

        this.reporter.flush(KEEP_GOING);

        Assertions.assertEquals(1, this.forum.reports.size(), "if the whole forum is failing, one request is enough");
    }

    @Test
    void aPlayerWhoGetsAServerErrorThreeTimesInARowIsDroppedWithOneWarning() {
        this.forum.groupReply = FakeForumApi.failingCall(ForumException.Kind.SERVER_ERROR);
        this.reporter.mark(NOTCH, "Notch");

        flushTimes(GroupReporter.SERVER_ERROR_TRIES + 2);

        Assertions.assertEquals(GroupReporter.SERVER_ERROR_TRIES, this.forum.reports.size());
        Assertions.assertEquals(1, this.log.count(Level.WARNING));
    }

    @Test
    void aPlayerTriedAgainAfterAServerErrorGoesBehindThoseWaitingSoTheyAreNotHeldUp() {
        this.forum.groupReply = () -> {
            if (this.forum.reports.getLast().startsWith(NOTCH.toString())) {
                throw new ForumException(ForumException.Kind.SERVER_ERROR, "Notch's record is broken");
            }
        };
        this.reporter.mark(NOTCH, null);
        this.reporter.mark(JEB, null);

        flushTimes(2);

        Assertions.assertEquals(List.of(NOTCH + " null [vip] [donor]", JEB + " null [default] []", NOTCH + " null [vip] [donor]"),
                this.forum.reports, "Jeb goes before Notch's second try");
    }

    private void flushTimes(int times) {
        for (int i = 0; i < times; i++) {
            this.reporter.flush(KEEP_GOING);
        }
    }

    @Test
    void aNewChangeStartsTheServerErrorCountAfresh() {
        this.forum.groupReply = FakeForumApi.failingCall(ForumException.Kind.SERVER_ERROR);
        this.reporter.mark(NOTCH, "Notch");
        flushTimes(GroupReporter.SERVER_ERROR_TRIES - 1);

        this.reporter.mark(NOTCH, null);
        flushTimes(GroupReporter.SERVER_ERROR_TRIES - 1);

        Assertions.assertEquals(0, this.log.count(Level.WARNING), "not dropped yet");
        this.forum.groupReply = () -> { };
        this.reporter.flush(KEEP_GOING);
        Assertions.assertEquals(2 * GroupReporter.SERVER_ERROR_TRIES - 1, this.forum.reports.size());
    }

    @Test
    void aSuccessfulReportStartsTheServerErrorCountAfresh() {
        this.reporter.mark(NOTCH, "Notch");
        this.forum.groupReply = FakeForumApi.failingCall(ForumException.Kind.SERVER_ERROR);
        flushTimes(GroupReporter.SERVER_ERROR_TRIES - 1);
        this.forum.groupReply = () -> { };
        this.reporter.flush(KEEP_GOING);

        this.reporter.mark(NOTCH, null);
        this.forum.groupReply = FakeForumApi.failingCall(ForumException.Kind.SERVER_ERROR);
        this.reporter.flush(KEEP_GOING);

        Assertions.assertEquals(0, this.log.count(Level.WARNING));
    }

    @Test
    void aNameFromTheEarlierMarkIsKeptWhenAServerErrorMeetsANewerMarkWithoutOne() {
        this.reporter.mark(NOTCH, "Notch");
        this.forum.groupReply = () -> {
            // The player's groups change again while the report is on its way.
            this.reporter.mark(NOTCH, null);
            throw new ForumException(ForumException.Kind.SERVER_ERROR, "500");
        };
        this.reporter.flush(KEEP_GOING);

        this.forum.groupReply = () -> { };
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
    void aReportTheForumTurnsDownDropsOnlyThatPlayer() {
        this.forum.groupReply = FakeForumApi.failingCall(ForumException.Kind.BAD_RESPONSE);
        this.reporter.mark(NOTCH, "Notch");
        this.reporter.mark(JEB, null);

        this.reporter.flush(KEEP_GOING);
        this.forum.groupReply = () -> { };
        this.reporter.flush(KEEP_GOING);

        Assertions.assertEquals(2, this.forum.reports.size());
        Assertions.assertEquals(2, this.log.count(Level.WARNING));
    }

    @Test
    void aFailureAboutOnePlayerDropsOnlyThemWithAWarning() {
        GroupReporter failingSource = reporterWhoseSourceThrows(new IllegalStateException("bad player data"));
        failingSource.mark(NOTCH, "Notch");

        failingSource.flush(KEEP_GOING);
        failingSource.flush(KEEP_GOING);

        Assertions.assertTrue(this.forum.reports.isEmpty());
        Assertions.assertEquals(1, this.log.count(Level.WARNING));
    }

    @Test
    void aResyncFailsWhenTheSourceFails() {
        GroupReporter failingSource = reporterWhoseSourceThrows(new IllegalStateException("bad player data"));

        Assertions.assertThrows(IllegalStateException.class, () -> failingSource.resync(NOTCH));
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
    void aResyncReportsAtOnceWithoutAName() {
        this.reporter.resync(NOTCH);

        Assertions.assertEquals(List.of(NOTCH + " null [vip] [donor]"), this.forum.reports);
    }

    @Test
    void aResyncFailsWhenTheForumCannotBeReached() {
        this.forum.groupReply = FakeForumApi.failingCall(ForumException.Kind.UNREACHABLE);

        Assertions.assertThrows(ForumException.class, () -> this.reporter.resync(NOTCH));
    }
}
