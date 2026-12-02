package com.minecraftcitiesnetwork.craftlink.groups;

import com.minecraftcitiesnetwork.craftlink.FakeForumApi;
import com.minecraftcitiesnetwork.craftlink.RecordingLog;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class GroupReporterTest {

    private static final UUID NOTCH = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");
    private static final UUID JEB = UUID.fromString("853c80ef-3c37-49fd-aa49-938b674adae6");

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

        this.reporter.flush();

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

        everyone.flush();
        Assertions.assertEquals(GroupReporter.FLUSH_LIMIT, this.forum.reports.size());

        everyone.flush();
        Assertions.assertEquals(GroupReporter.FLUSH_LIMIT + 5, this.forum.reports.size());
    }

    @Test
    void aPlayerMarkedWithoutANameIsReportedWithoutOne() {
        this.reporter.mark(JEB, null);

        this.reporter.flush();

        Assertions.assertEquals(List.of(JEB + " null [default] []"), this.forum.reports);
    }

    @Test
    void eachMarkedPlayerIsReportedOnceAndThenUnmarked() {
        this.reporter.mark(NOTCH, "Notch");
        this.reporter.mark(JEB, null);

        this.reporter.flush();
        this.reporter.flush();

        Assertions.assertEquals(2, this.forum.reports.size());
    }

    @Test
    void aForumFailureStopsTheFlushAndKeepsEveryoneMarked() {
        this.forum.groupReply = FakeForumApi.failingCall(ForumException.Kind.UNREACHABLE);
        this.reporter.mark(NOTCH, "Notch");
        this.reporter.mark(JEB, null);

        Assertions.assertThrows(ForumException.class, this.reporter::flush);
        Assertions.assertEquals(1, this.forum.reports.size());

        this.forum.groupReply = () -> { };
        this.reporter.flush();

        Assertions.assertEquals(3, this.forum.reports.size());
        Assertions.assertTrue(this.forum.reports.contains(NOTCH + " Notch [vip] [donor]"));
    }

    @Test
    void aNameMarkedWhileAFailedReportWasInFlightIsKept() {
        this.reporter.mark(NOTCH, "OldName");
        this.forum.groupReply = () -> {
            // The player rejoins under a new name while the report is on its way.
            this.reporter.mark(NOTCH, "NewName");
            throw new ForumException(ForumException.Kind.UNREACHABLE, "down");
        };
        Assertions.assertThrows(ForumException.class, this.reporter::flush);

        this.forum.groupReply = () -> { };
        this.reporter.flush();

        Assertions.assertEquals(NOTCH + " NewName [vip] [donor]", this.forum.reports.getLast());
    }

    @Test
    void aReportTheForumTurnsDownDropsOnlyThatPlayer() {
        this.forum.groupReply = FakeForumApi.failingCall(ForumException.Kind.BAD_RESPONSE);
        this.reporter.mark(NOTCH, "Notch");
        this.reporter.mark(JEB, null);

        this.reporter.flush();
        this.forum.groupReply = () -> { };
        this.reporter.flush();

        Assertions.assertEquals(2, this.forum.reports.size());
        Assertions.assertEquals(2, this.log.count(Level.WARNING));
    }

    @Test
    void aPlayerLuckPermsFailsToLoadIsDroppedWithAWarning() {
        GroupReporter failingSource = reporterWhoseSourceThrows(new IllegalStateException("bad player data"));
        failingSource.mark(NOTCH, "Notch");

        failingSource.flush();
        failingSource.flush();

        Assertions.assertTrue(this.forum.reports.isEmpty());
        Assertions.assertEquals(1, this.log.count(Level.WARNING));
    }

    @Test
    void aResyncFailsWhenLuckPermsCannotLoadThePlayer() {
        GroupReporter failingSource = reporterWhoseSourceThrows(new IllegalStateException("bad player data"));

        Assertions.assertThrows(IllegalStateException.class, () -> failingSource.resync(NOTCH));
    }

    @Test
    void anUnavailableSourceStopsTheFlushAndKeepsEveryoneMarked() {
        boolean[] down = {true};
        GroupReporter reporter = new GroupReporter(this.forum, player -> {
            if (down[0]) {
                throw new GroupSource.Unavailable("storage down", new IllegalStateException());
            }
            return this.players.get(player);
        }, this.log.logger);
        reporter.mark(NOTCH, "Notch");
        reporter.mark(JEB, null);

        reporter.flush();
        Assertions.assertTrue(this.forum.reports.isEmpty());
        Assertions.assertEquals(1, this.log.count(Level.WARNING), "one warning, not one per player");

        down[0] = false;
        reporter.flush();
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
