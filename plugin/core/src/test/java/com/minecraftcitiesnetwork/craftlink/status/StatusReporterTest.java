package com.minecraftcitiesnetwork.craftlink.status;

import com.minecraftcitiesnetwork.craftlink.FakeForumApi;
import com.minecraftcitiesnetwork.craftlink.MutableClock;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.ServerStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class StatusReporterTest {

    private static final ServerStatus FIVE = new ServerStatus(5, 20);
    private static final ServerStatus SIX = new ServerStatus(6, 20);

    private final FakeForumApi forum = new FakeForumApi();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-01T12:00:00Z"));
    private ServerStatus current = FIVE;
    private final StatusReporter reporter = new StatusReporter(this.forum,
            () -> Optional.of(this.current), this.clock);

    @Test
    void theFirstReportIsSent() {
        this.reporter.report();

        Assertions.assertEquals(List.of(FIVE), this.forum.statuses);
    }

    @Test
    void anUnchangedStatusIsNotSentAgainWithinTheHeartbeat() {
        this.reporter.report();
        this.clock.advance(Duration.ofSeconds(29));
        this.reporter.report();

        Assertions.assertEquals(List.of(FIVE), this.forum.statuses);
    }

    @Test
    void anUnchangedStatusIsSentAgainAtTheHeartbeat() {
        this.reporter.report();
        this.clock.advance(StatusReporter.HEARTBEAT);
        this.reporter.report();

        Assertions.assertEquals(List.of(FIVE, FIVE), this.forum.statuses);
    }

    @Test
    void aChangedStatusIsSentAtOnce() {
        this.reporter.report();
        this.current = SIX;
        this.reporter.report();

        Assertions.assertEquals(List.of(FIVE, SIX), this.forum.statuses);
    }

    @Test
    void aBusyMainThreadSkipsTheReport() {
        StatusReporter busy = new StatusReporter(this.forum, Optional::empty, this.clock);

        busy.report();

        Assertions.assertTrue(this.forum.statuses.isEmpty());
    }

    @Test
    void aFailedReportIsSentAgainNextTime() {
        this.forum.statusReply = FakeForumApi.failingCall(ForumException.Kind.UNREACHABLE);
        Assertions.assertThrows(ForumException.class, this.reporter::report);

        this.forum.statusReply = () -> { };
        this.reporter.report();

        Assertions.assertEquals(List.of(FIVE, FIVE), this.forum.statuses);
    }
}
