package com.minecraftcitiesnetwork.craftlink.libertybans;

import com.minecraftcitiesnetwork.craftlink.punishment.HistoryCursor;
import com.minecraftcitiesnetwork.craftlink.punishment.HistoryPage;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentRecord;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentSource;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import space.arim.libertybans.api.AddressVictim;
import space.arim.libertybans.api.CompositeVictim;
import space.arim.libertybans.api.NetworkAddress;
import space.arim.libertybans.api.PlayerVictim;
import space.arim.libertybans.api.PunishmentType;

class LibertyBansSourceTest {

    private static final UUID NOTCH = FakePunishment.NOTCH;
    private static final UUID JEB = UUID.fromString("853c80ef-3c37-49fd-aa49-938b674adae6");
    private static final NetworkAddress ADDRESS = NetworkAddress.of(new byte[] {(byte) 203, 0, 113, 7});
    private static final Duration SHORT = Duration.ofMillis(200);

    private final FakeLibertyBans libertyBans = new FakeLibertyBans();
    private final LibertyBansSource source = new LibertyBansSource(this.libertyBans.api, SHORT, SHORT);

    private void history(@NotNull FakePunishment... punishments) {
        this.libertyBans.history.addAll(List.of(punishments));
    }

    private static @NotNull FakePunishment ban(long id, long secondsAfterStart) {
        return FakePunishment.ban(id).start(FakePunishment.START.plusSeconds(secondsAfterStart));
    }

    private static @NotNull List<Long> ids(@NotNull List<PunishmentRecord> records) {
        return records.stream().map(PunishmentRecord::id).toList();
    }

    @Test
    void pagesCoverAllOfHistoryOnceOldestFirst() {
        // Three share a start, so that a page ends between them.
        history(ban(9, 5), ban(2, 0), ban(4, 5), ban(3, 5), ban(1, 7), ban(5, 8), ban(6, 9));

        List<Long> read = new ArrayList<>();
        HistoryPage page = this.source.historyAfter(null, 2);
        read.addAll(ids(page.records()));
        while (!page.end()) {
            page = this.source.historyAfter(page.last(), 2);
            read.addAll(ids(page.records()));
        }

        Assertions.assertEquals(List.of(2L, 3L, 4L, 9L, 1L, 5L, 6L), read);
    }

    @Test
    void historyIncludesPunishmentsNoLongerActive() {
        history(ban(1, 0));

        Assertions.assertEquals(List.of(1L), ids(this.source.historyAfter(null, 50).records()));
    }

    @Test
    void theNextPageIsFullEvenWhenTheCursorsPunishmentIsGone() {
        history(ban(2, 1), ban(3, 2), ban(4, 3));

        HistoryPage page = this.source.historyAfter(new HistoryCursor(FakePunishment.START, 1), 2);

        Assertions.assertEquals(List.of(2L, 3L), ids(page.records()));
        Assertions.assertEquals(new HistoryCursor(FakePunishment.START.plusSeconds(2), 3), page.last());
        Assertions.assertFalse(page.end());
    }

    @Test
    void aPageWithOnlyAddressesStillMovesTheCursor() {
        history(ban(1, 0).victim(AddressVictim.of(ADDRESS)), ban(2, 1).victim(AddressVictim.of(ADDRESS)), ban(3, 2));

        HistoryPage page = this.source.historyAfter(null, 2);

        Assertions.assertEquals(List.of(), page.records());
        Assertions.assertEquals(new HistoryCursor(FakePunishment.START.plusSeconds(1), 2), page.last());
        Assertions.assertFalse(page.end());
    }

    @Test
    void whenNothingIsNewThePageIsEmptyAndTheEnd() {
        history(ban(1, 0));

        HistoryPage page = this.source.historyAfter(new HistoryCursor(FakePunishment.START, 1), 50);

        Assertions.assertEquals(new HistoryPage(List.of(), null, true), page);
    }

    @Test
    void activeHasOnlyThoseInForceAndOnPlayers() {
        history(ban(1, 0), ban(2, 1), ban(3, 2).victim(AddressVictim.of(ADDRESS)));
        this.libertyBans.active.addAll(Set.of(2L, 3L));

        Assertions.assertEquals(List.of(2L), ids(this.source.active()));
    }

    @Test
    void findLeavesOutWhatIsGone() {
        history(ban(1, 0), ban(2, 1));

        Assertions.assertEquals(Set.of(2L), this.source.find(List.of(2L, 7L)).keySet());
    }

    @Test
    void recentMutesAreThePlayersOwnLatest() {
        history(ban(1, 1).type(PunishmentType.MUTE), ban(2, 2).type(PunishmentType.MUTE), ban(3, 3).type(PunishmentType.MUTE),
                ban(4, 4), ban(5, 5).type(PunishmentType.MUTE).victim(PlayerVictim.of(JEB)),
                ban(6, 6).type(PunishmentType.MUTE).victim(CompositeVictim.of(NOTCH, ADDRESS)));

        Assertions.assertEquals(List.of(3L, 2L), ids(this.source.recentMutes(NOTCH, 2)));
    }

    @Test
    void noAnswerInTimeIsAnOutage() {
        this.libertyBans.trouble = FakeLibertyBans.FUTURES::newIncompleteFuture;

        assertEveryReadIsUnavailable();
    }

    @Test
    void aFailedReadIsAnOutage() {
        this.libertyBans.trouble = () -> FakeLibertyBans.FUTURES.failedFuture(new IllegalStateException("database closed"));

        assertEveryReadIsUnavailable();
    }

    @Test
    void aRefusedReadIsAnOutage() {
        this.libertyBans.trouble = () -> {
            throw new RejectedExecutionException("restarting");
        };

        assertEveryReadIsUnavailable();
    }

    @Test
    void aReadThatLibertyBansCancelledIsAnOutageNotAStop() {
        this.libertyBans.trouble = () -> FakeLibertyBans.FUTURES.failedFuture(new CancellationException());

        assertEveryReadIsUnavailable();
    }

    private void assertEveryReadIsUnavailable() {
        Assertions.assertThrows(PunishmentSource.Unavailable.class, () -> this.source.historyAfter(null, 50));
        Assertions.assertThrows(PunishmentSource.Unavailable.class, this.source::active);
        Assertions.assertThrows(PunishmentSource.Unavailable.class, () -> this.source.find(List.of(1L)));
        Assertions.assertThrows(PunishmentSource.Unavailable.class, () -> this.source.recentMutes(NOTCH, 10));
    }

    @Test
    void anInterruptedReadIsAStopAndKeepsTheInterrupt() {
        this.libertyBans.trouble = FakeLibertyBans.FUTURES::newIncompleteFuture;

        Thread.currentThread().interrupt();
        try {
            Assertions.assertThrows(CancellationException.class, this.source::active);
        } finally {
            // Clears it for the tests that follow.
            Assertions.assertTrue(Thread.interrupted());
        }
    }

    @Test
    void namesThatAreUnknownSlowOrFailedAreLeftOut() {
        UUID slow = new UUID(0, 1);
        UUID failed = new UUID(0, 2);
        UUID refused = new UUID(0, 3);
        UUID unknown = new UUID(0, 4);
        this.libertyBans.names.put(NOTCH, () -> FakeLibertyBans.FUTURES.completedFuture(Optional.of("Notch")));
        this.libertyBans.names.put(JEB, () -> FakeLibertyBans.FUTURES.completedFuture(Optional.of("jeb_")));
        this.libertyBans.names.put(slow, FakeLibertyBans.FUTURES::newIncompleteFuture);
        this.libertyBans.names.put(failed, () -> FakeLibertyBans.FUTURES.failedFuture(new IllegalStateException("no database")));
        this.libertyBans.names.put(refused, () -> {
            throw new RejectedExecutionException("restarting");
        });

        Assertions.assertEquals(Map.of(NOTCH, "Notch", JEB, "jeb_"),
                this.source.names(Set.of(NOTCH, JEB, slow, failed, refused, unknown)));
    }

    @Test
    void manySlowAnswersShareOneWait() {
        List<Long> ids = LongStream.range(0, 50).boxed().toList();
        Set<UUID> players = ids.stream().map(id -> new UUID(1, id)).collect(Collectors.toSet());
        players.forEach(player -> this.libertyBans.names.put(player, FakeLibertyBans.FUTURES::newIncompleteFuture));

        // Fifty waits in a row would take 10 seconds.
        Assertions.assertTimeout(Duration.ofSeconds(3), () -> this.source.names(players));
    }

    @Test
    void lookingUpManyIdsWaitsOnceNotOncePerId() {
        // Each answers just within the limit after the one before it has, so only the total is over it.
        AtomicInteger calls = new AtomicInteger();
        this.libertyBans.trouble = () -> FakeLibertyBans.FUTURES.newIncompleteFuture()
                .completeOnTimeout(Optional.empty(), 150L * calls.incrementAndGet(), TimeUnit.MILLISECONDS);

        Assertions.assertThrows(PunishmentSource.Unavailable.class, () -> this.source.find(List.of(1L, 2L, 3L, 4L)));
    }
}
