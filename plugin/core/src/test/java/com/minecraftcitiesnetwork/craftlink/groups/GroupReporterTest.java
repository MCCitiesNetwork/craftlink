package com.minecraftcitiesnetwork.craftlink.groups;

import com.minecraftcitiesnetwork.craftlink.FakeForumApi;
import com.minecraftcitiesnetwork.craftlink.RecordingLog;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.GroupReportOutcome;
import java.util.HashMap;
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
    private final Map<UUID, PlayerGroups> players = new HashMap<>(Map.of(
            NOTCH, new PlayerGroups("Notch", Set.of("vip"), Set.of("donor")),
            JEB, new PlayerGroups(null, Set.of("default"), Set.of())));
    private final GroupSource source = player -> CompletableFuture.completedFuture(Optional.ofNullable(this.players.get(player)));
    private final GroupReporter reporter = new GroupReporter(this.forum, this.source, this.log.logger);

    @Test
    void severalChangesToOnePlayerSendOneReport() {
        this.reporter.mark(NOTCH);
        this.reporter.mark(NOTCH);
        this.reporter.mark(NOTCH);

        this.reporter.flush().join();

        Assertions.assertEquals(List.of(NOTCH + " Notch [vip] [donor]"), this.forum.reports);
    }

    @Test
    void eachMarkedPlayerIsReportedOnceAndThenUnmarked() {
        this.reporter.mark(NOTCH);
        this.reporter.mark(JEB);

        this.reporter.flush().join();
        this.reporter.flush().join();

        Assertions.assertEquals(2, this.forum.reports.size());
        Assertions.assertTrue(this.forum.reports.contains(JEB + " null [default] []"));
    }

    @Test
    void anUnlinkedPlayerIsUnmarked() {
        this.forum.groupReply = () -> CompletableFuture.completedFuture(new GroupReportOutcome.NotLinked());
        this.reporter.mark(NOTCH);

        this.reporter.flush().join();
        this.reporter.flush().join();

        Assertions.assertEquals(1, this.forum.reports.size());
    }

    @Test
    void aForumFailureKeepsThePlayerMarkedForTheNextFlush() {
        this.forum.groupReply = () -> FakeForumApi.failing(ForumException.Kind.UNREACHABLE);
        this.reporter.mark(NOTCH);
        this.reporter.flush().join();

        this.forum.groupReply = () -> CompletableFuture.completedFuture(new GroupReportOutcome.Applied());
        this.reporter.flush().join();
        this.reporter.flush().join();

        Assertions.assertEquals(2, this.forum.reports.size());
    }

    @Test
    void aPlayerLuckPermsDoesNotKnowIsUnmarkedWithOneWarning() {
        UUID stranger = UUID.randomUUID();
        this.reporter.mark(stranger);

        this.reporter.flush().join();
        this.reporter.flush().join();

        Assertions.assertTrue(this.forum.reports.isEmpty());
        Assertions.assertEquals(1, this.log.count(Level.WARNING));
    }

    @Test
    void aResyncReportsAtOnce() {
        this.reporter.resync(NOTCH).join();

        Assertions.assertEquals(List.of(NOTCH + " Notch [vip] [donor]"), this.forum.reports);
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
