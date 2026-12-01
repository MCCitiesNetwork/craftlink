package com.minecraftcitiesnetwork.craftlink.groups;

import com.minecraftcitiesnetwork.craftlink.FakeForumApi;
import com.minecraftcitiesnetwork.craftlink.RecordingLog;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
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
    private final GroupSource source = player -> CompletableFuture.completedFuture(Optional.ofNullable(this.players.get(player)));
    private final GroupReporter reporter = new GroupReporter(this.forum, this.source, this.log.logger);

    @Test
    void severalChangesToOnePlayerSendOneReport() {
        this.reporter.mark(NOTCH, "Notch");
        this.reporter.mark(NOTCH, null);
        this.reporter.mark(NOTCH, null);

        this.reporter.flush().join();

        Assertions.assertEquals(List.of(NOTCH + " Notch [vip] [donor]"), this.forum.reports);
    }

    @Test
    void aFlushReportsAtMostTheLimitAndLeavesTheRestForTheNext() {
        GroupReporter everyone = new GroupReporter(this.forum,
                player -> CompletableFuture.completedFuture(Optional.of(new PlayerGroups(Set.of("default"), Set.of()))),
                this.log.logger);
        for (int i = 0; i < GroupReporter.FLUSH_LIMIT + 5; i++) {
            everyone.mark(UUID.randomUUID(), null);
        }

        everyone.flush().join();
        Assertions.assertEquals(GroupReporter.FLUSH_LIMIT, this.forum.reports.size());

        everyone.flush().join();
        Assertions.assertEquals(GroupReporter.FLUSH_LIMIT + 5, this.forum.reports.size());
    }

    @Test
    void aPlayerMarkedWithoutANameIsReportedWithoutOne() {
        this.reporter.mark(JEB, null);

        this.reporter.flush().join();

        Assertions.assertEquals(List.of(JEB + " null [default] []"), this.forum.reports);
    }

    @Test
    void eachMarkedPlayerIsReportedOnceAndThenUnmarked() {
        this.reporter.mark(NOTCH, "Notch");
        this.reporter.mark(JEB, null);

        this.reporter.flush().join();
        this.reporter.flush().join();

        Assertions.assertEquals(2, this.forum.reports.size());
    }

    @Test
    void aForumFailureStopsTheFlushAndKeepsEveryoneMarked() {
        this.forum.groupReply = () -> FakeForumApi.failing(ForumException.Kind.UNREACHABLE);
        this.reporter.mark(NOTCH, "Notch");
        this.reporter.mark(JEB, null);

        Assertions.assertThrows(CompletionException.class, () -> this.reporter.flush().join());
        Assertions.assertEquals(1, this.forum.reports.size());

        this.forum.groupReply = () -> CompletableFuture.completedFuture(null);
        this.reporter.flush().join();

        Assertions.assertEquals(3, this.forum.reports.size());
        Assertions.assertTrue(this.forum.reports.contains(NOTCH + " Notch [vip] [donor]"));
    }

    @Test
    void aReportTheForumTurnsDownDropsOnlyThatPlayer() {
        this.forum.groupReply = () -> FakeForumApi.failing(ForumException.Kind.BAD_RESPONSE);
        this.reporter.mark(NOTCH, "Notch");
        this.reporter.mark(JEB, null);

        this.reporter.flush().join();
        this.forum.groupReply = () -> CompletableFuture.completedFuture(null);
        this.reporter.flush().join();

        Assertions.assertEquals(2, this.forum.reports.size());
        Assertions.assertEquals(2, this.log.count(Level.WARNING));
    }

    @Test
    void aPlayerLuckPermsFailsToLoadIsDroppedWithAWarning() {
        GroupReporter failingSource = new GroupReporter(this.forum,
                player -> CompletableFuture.failedFuture(new IllegalStateException("storage down")), this.log.logger);
        failingSource.mark(NOTCH, "Notch");

        failingSource.flush().join();
        failingSource.flush().join();

        Assertions.assertTrue(this.forum.reports.isEmpty());
        Assertions.assertEquals(1, this.log.count(Level.WARNING));
    }

    @Test
    void aPlayerLuckPermsDoesNotKnowIsUnmarkedWithOneWarning() {
        this.reporter.mark(UUID.randomUUID(), null);

        this.reporter.flush().join();
        this.reporter.flush().join();

        Assertions.assertTrue(this.forum.reports.isEmpty());
        Assertions.assertEquals(1, this.log.count(Level.WARNING));
    }

    @Test
    void aResyncReportsAtOnceWithoutAName() {
        this.reporter.resync(NOTCH).join();

        Assertions.assertEquals(List.of(NOTCH + " null [vip] [donor]"), this.forum.reports);
    }

    @Test
    void aResyncOfAPlayerLuckPermsDoesNotKnowFails() {
        Assertions.assertThrows(CompletionException.class, () -> this.reporter.resync(UUID.randomUUID()).join());
    }

    @Test
    void aResyncFailsWhenTheForumCannotBeReached() {
        this.forum.groupReply = () -> FakeForumApi.failing(ForumException.Kind.UNREACHABLE);

        Assertions.assertThrows(CompletionException.class, () -> this.reporter.resync(NOTCH).join());
    }
}
