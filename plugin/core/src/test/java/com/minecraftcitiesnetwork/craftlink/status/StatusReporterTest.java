package com.minecraftcitiesnetwork.craftlink.status;

import com.minecraftcitiesnetwork.craftlink.FakeForumApi;
import com.minecraftcitiesnetwork.craftlink.MutableClock;
import com.minecraftcitiesnetwork.craftlink.RecordingLog;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.ServerStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class StatusReporterTest {

    private static final ServerStatus FIVE = new ServerStatus(5, 20, Set.of());
    private static final ServerStatus SIX = new ServerStatus(6, 20, Set.of());
    private static final UUID INSTANCE = UUID.fromString("5b4c7f0e-2d2a-4f8e-9a51-3c1e7b2f6d90");

    private final FakeForumApi forum = new FakeForumApi();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-01T12:00:00Z"));
    private ServerStatus current = FIVE;
    private final RecordingLog log = new RecordingLog();
    private final StatusReporter reporter = new StatusReporter(this.forum,
            () -> Optional.of(this.current), this.clock, INSTANCE, this.log.logger);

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
    void aChangedSetOfActionsIsSentAtOnce() {
        ServerStatus acting = new ServerStatus(5, 20, Set.of("punishment"));
        this.reporter.report();
        this.current = acting;
        this.reporter.report();
        this.current = FIVE;
        this.reporter.report();

        Assertions.assertEquals(List.of(FIVE, acting, FIVE), this.forum.statuses);
    }

    @Test
    void aBusyMainThreadSkipsTheReport() {
        StatusReporter busy = new StatusReporter(this.forum, Optional::empty, this.clock, INSTANCE, this.log.logger);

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

    @Test
    void eachReportCarriesThisServersInstanceId() {
        this.reporter.report();

        Assertions.assertEquals(List.of(INSTANCE), this.forum.instances);
    }

    @Test
    void aSharedKeyIsWarnedAboutOnceAndItsEndLogged() {
        this.forum.sharedKey = () -> true;
        this.reporter.report();
        this.clock.advance(StatusReporter.HEARTBEAT);
        this.reporter.report();

        Assertions.assertTrue(this.reporter.sharedKey());
        Assertions.assertEquals(1, this.log.count(Level.WARNING));

        this.forum.sharedKey = () -> false;
        this.clock.advance(StatusReporter.HEARTBEAT);
        this.reporter.report();

        Assertions.assertFalse(this.reporter.sharedKey());
        Assertions.assertEquals(1, this.log.count(Level.INFO));
    }

    @Test
    void forgettingClearsTheSharedKeyAndReportsAgainAtOnce() {
        this.forum.sharedKey = () -> true;
        this.reporter.report();

        this.reporter.forget();

        Assertions.assertFalse(this.reporter.sharedKey(), "a reload may have changed the key");
        Assertions.assertEquals(0, this.log.count(Level.INFO), "nothing is known yet, so nothing is logged");
        this.forum.sharedKey = () -> false;
        this.reporter.report();
        Assertions.assertEquals(List.of(FIVE, FIVE), this.forum.statuses);
    }
}
