package com.minecraftcitiesnetwork.craftlink.vote;

import com.minecraftcitiesnetwork.craftlink.FakeForumApi;
import com.minecraftcitiesnetwork.craftlink.MutableClock;
import com.minecraftcitiesnetwork.craftlink.RecordingLog;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.VoteResult;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

@Timeout(30)
class VoteReporterTest {

    private static final Instant NOW = Instant.ofEpochSecond(1_798_162_345);
    private static final BooleanSupplier KEEP_GOING = () -> false;

    @TempDir
    Path folder;

    private final FakeForumApi forum = new FakeForumApi();
    private final MutableClock clock = new MutableClock(NOW);
    private final RecordingLog log = new RecordingLog();
    private final Players players = new Players();
    private final VoteReporter reporter = new VoteReporter(this.forum, this.players, this.clock, this.log.logger);
    private VoteQueue queue;

    @BeforeEach
    void openQueue() {
        this.queue = VoteQueue.open(this.folder.resolve("votes.json"), this.clock, this.log.logger);
        this.reporter.queue(this.queue);
    }

    @AfterEach
    void closeQueue() {
        this.queue.close();
    }

    @Test
    void aVoteIsSentWithThePlayersIdAndOwnCapitals() {
        this.queue.add(" notch", "MineRank");
        UUID id = this.queue.waiting().getFirst().id();

        Assertions.assertFalse(run());

        Assertions.assertEquals(List.of(new VoteRecord(id, playerId("notch"), "NOTCH", "MineRank", NOW)),
                this.forum.voteBatches.getFirst());
        Assertions.assertEquals(0, this.queue.size());
        Assertions.assertEquals(List.of(), this.log.messages());
    }

    @Test
    void aNameTheForumWouldRefuseGivesWayToTheTypedOne() {
        this.players.shownAs = "Not a name";
        this.queue.add("Notch", "MineRank");

        run();

        Assertions.assertEquals("Notch", this.forum.voteBatches.getFirst().getFirst().name());
    }

    @Test
    void aVoteForANameThatNeverJoinedIsNotSentOrKept() {
        this.players.unknown.add("nobody");
        this.queue.add("Nobody", "MineRank");
        this.queue.add("Notch", "MineRank");

        run();

        Assertions.assertEquals(List.of("NOTCH"), sentNames());
        Assertions.assertEquals(0, this.queue.size());
    }

    @Test
    void withoutAModuleNothingHappensAndThereIsNoStatus() {
        this.queue.add("Notch", "MineRank");
        this.reporter.queue(null);

        Assertions.assertFalse(run());

        Assertions.assertEquals(List.of(), this.players.asked);
        Assertions.assertNull(this.reporter.status());
    }

    @Test
    void theStatusSaysHowManyWaitAndWhenTheLastOneCame() {
        Assertions.assertEquals(new VoteStatus(0, null), this.reporter.status());
        this.queue.add("Notch", "MineRank");
        Assertions.assertEquals(new VoteStatus(1, NOW), this.reporter.status());
        run();
        Assertions.assertEquals(new VoteStatus(0, NOW), this.reporter.status());
    }

    @Test
    void aBacklogGoesFiftyNamesAndFiftyVotesACycle() {
        addPlayers(120);

        Assertions.assertTrue(run());
        Assertions.assertEquals(50, this.players.asked.size());
        Assertions.assertEquals(50, this.forum.votes.size());
        Assertions.assertTrue(run());
        Assertions.assertFalse(run());

        Assertions.assertEquals(120, this.forum.votes.size());
        Assertions.assertEquals(List.of(50, 50, 20), batchSizes());
    }

    @Test
    void severalVotesOfOnePlayerCostOneLookup() {
        this.queue.add("Notch", "MineRank");
        this.queue.add("nOTCH", "PlanetMinecraft.com");

        run();

        Assertions.assertEquals(1, this.players.asked.size());
        Assertions.assertEquals(2, this.forum.votes.size());
    }

    // Lookups that fail

    @Test
    void aFailedLookupKeepsTheVoteAndEndsTheLookupsOfThisCycleOnly() {
        this.players.down = true;
        this.queue.add("Notch", "MineRank");
        this.queue.add("Jeb_", "MineRank");

        Assertions.assertThrows(PlayerLookup.Unavailable.class, this::run);
        Assertions.assertEquals(1, this.players.asked.size());
        Assertions.assertEquals(2, this.queue.size());

        this.players.down = false;
        run();
        Assertions.assertEquals(Set.of("NOTCH", "JEB_"), Set.copyOf(sentNames()));
    }

    @Test
    void aFailedLookupDoesNotKeepBackVotesWhosePlayerIsKnown() {
        this.queue.add("Notch", "MineRank");
        this.forum.voteGate = batch -> FakeForumApi.failingCall(ForumException.Kind.UNREACHABLE).run();
        Assertions.assertThrows(ForumException.class, this::run);
        this.forum.voteGate = batch -> { };
        this.queue.add("Jeb_", "MineRank");
        this.players.down = true;

        Assertions.assertThrows(PlayerLookup.Unavailable.class, this::run);

        Assertions.assertEquals(List.of("NOTCH"), sentNames());
    }

    @Test
    void aNameWhoseLookupAlwaysFailsHoldsUpNobody() {
        this.players.broken.add("cursed");
        this.queue.add("Cursed", "MineRank");
        addPlayers(3);

        Assertions.assertThrows(PlayerLookup.Unavailable.class, this::run);
        Assertions.assertThrows(PlayerLookup.Unavailable.class, this::run);

        Assertions.assertEquals(3, this.forum.votes.size());
        Assertions.assertEquals(1, this.queue.size());
    }

    @Test
    void anUnexpectedErrorInALookupIsTreatedAsAnOutage() {
        VoteReporter broken = new VoteReporter(this.forum, name -> {
            throw new IllegalStateException("bug");
        }, this.clock, this.log.logger);
        broken.queue(this.queue);
        this.queue.add("Notch", "MineRank");

        Assertions.assertThrows(PlayerLookup.Unavailable.class, () -> broken.run(KEEP_GOING));
        Assertions.assertEquals(1, this.queue.size());
    }

    @Test
    void slowLookupsStopAfterTenSecondsSoTheRestOfTheCycleRuns() {
        addPlayers(10);
        this.players.takes = Duration.ofSeconds(4);

        run();

        Assertions.assertEquals(3, this.players.asked.size());
        Assertions.assertEquals(3, this.forum.votes.size());
    }

    // The forum

    @Test
    void anOutageKeepsTheVotesAndSendsTheSameIdsAgain() {
        this.queue.add("Notch", "MineRank");
        UUID id = this.queue.waiting().getFirst().id();
        // The forum took it, but the reply was lost.
        this.forum.voteGate = batch -> {
            batch.forEach(vote -> this.forum.votes.put(vote.id(), vote));
            throw new ForumException(ForumException.Kind.UNREACHABLE, "lost");
        };
        Assertions.assertThrows(ForumException.class, this::run);
        Assertions.assertEquals(1, this.queue.size());

        this.forum.voteGate = batch -> { };
        run();

        Assertions.assertEquals(2, this.forum.voteBatches.size());
        Assertions.assertEquals(Set.of(id), this.forum.votes.keySet());
        Assertions.assertEquals(1, this.players.asked.size(), "the player was found before");
        Assertions.assertEquals(0, this.queue.size());
    }

    @Test
    void anOutagePartWayThroughABacklogLosesNothing() {
        addPlayers(120);
        run();
        this.forum.voteGate = batch -> FakeForumApi.failingCall(ForumException.Kind.UNREACHABLE).run();
        Assertions.assertThrows(ForumException.class, this::run);
        this.forum.voteGate = batch -> { };
        for (int i = 0; i < 3; i++) {
            run();
        }

        Assertions.assertEquals(120, this.forum.votes.size());
        Assertions.assertEquals(0, this.queue.size());
    }

    @Test
    void votesLeftByARestartAreSentAfterIt() {
        this.queue.add("Notch", "MineRank");
        UUID id = this.queue.waiting().getFirst().id();
        this.queue.close();

        VoteQueue restarted = VoteQueue.open(this.folder.resolve("votes.json"), this.clock, this.log.logger);
        // Reads the file before it returns.
        restarted.close();
        this.reporter.queue(restarted);
        run();

        Assertions.assertEquals(Set.of(id), this.forum.votes.keySet());
    }

    @Test
    void aVoteTheForumRefusesIsDroppedWithAWarning() {
        this.forum.voteResults = vote -> new VoteResult.Refused("craftlink_invalid_vote");
        this.queue.add("Notch", "MineRank");

        run();

        Assertions.assertEquals(0, this.queue.size());
        Assertions.assertEquals(1, this.log.count(Level.WARNING));
        Assertions.assertTrue(this.log.last().contains("craftlink_invalid_vote"));
    }

    @Test
    void votesTheForumCantStoreAreKeptAndHoldUpNobody() {
        addPlayers(50);
        Set<String> cursed = new HashSet<>(this.queue.waiting().stream().map(vote -> vote.typedName().toUpperCase(Locale.ROOT)).toList());
        this.forum.voteResults = vote -> cursed.contains(vote.name()) ? new VoteResult.StoreFailed() : new VoteResult.Done();
        this.queue.add("Notch", "MineRank");

        run();
        run();

        Assertions.assertEquals(1, this.forum.votes.size(), "the 51st went through");
        Assertions.assertEquals(50, this.queue.size());
        Assertions.assertEquals(1, this.log.count(Level.WARNING));

        Assertions.assertFalse(run(), "no hurry after a failure");
        Assertions.assertEquals(2, this.forum.voteBatches.size(), "they are not sent each cycle");
        this.forum.voteResults = vote -> new VoteResult.Done();
        this.clock.advance(Duration.ofMinutes(1));
        run();
        Assertions.assertEquals(51, this.forum.votes.size());
    }

    @Test
    void aVoteTheForumNeverStoresIsTriedLessAndLessOften() {
        this.forum.voteResults = vote -> new VoteResult.StoreFailed();
        this.queue.add("Notch", "MineRank");

        for (int minute = 0; minute < 24 * 60; minute++) {
            run();
            this.clock.advance(Duration.ofMinutes(1));
        }

        // After 0, 1, 3, 7, 15 and 31 minutes, then each hour.
        Assertions.assertEquals(29, this.forum.voteBatches.size());
        Assertions.assertEquals(1, this.queue.size());
    }

    /** Such as a firewall that dislikes one site's name, or a bug on the forum that one vote triggers. */
    @ParameterizedTest
    @EnumSource(value = ForumException.Kind.class, names = {"BAD_RESPONSE", "SERVER_ERROR"})
    void oneVoteThatSpoilsItsWholeBatchHoldsUpNobodyForLong(ForumException.Kind kind) {
        addPlayers(60);
        this.queue.add("Cursed", "DROP TABLE");
        addPlayers(60);
        this.forum.voteGate = batch -> {
            if (batch.stream().anyMatch(vote -> vote.site().equals("DROP TABLE"))) {
                throw new ForumException(kind, "Blocked");
            }
        };

        runFor(Duration.ofMinutes(5));

        Assertions.assertEquals(120, this.forum.votes.size());
        Assertions.assertEquals(List.of("Cursed"), this.queue.waiting().stream().map(PendingVote::typedName).toList());

        int before = this.forum.voteBatches.size();
        this.queue.add("Notch", "MineRank");
        runFor(Duration.ofHours(1));
        Assertions.assertEquals("NOTCH", this.forum.voteBatches.get(before).getFirst().name());
        Assertions.assertTrue(this.forum.voteBatches.stream().skip(before).allMatch(batch -> batch.size() == 1),
                "a vote that spoiled a batch is only ever sent alone again");
    }

    @Test
    void aForumThatFailsEveryBatchIsAskedOnceAMinuteAndLoggedOnce() {
        addPlayers(60);
        this.forum.voteGate = batch -> FakeForumApi.failingCall(ForumException.Kind.SERVER_ERROR).run();

        runFor(Duration.ofHours(1));

        Assertions.assertTrue(this.forum.voteBatches.size() <= 66, "sent " + this.forum.voteBatches.size());
        Assertions.assertEquals(1, this.log.count(Level.WARNING));
        Assertions.assertEquals(60, this.queue.size());

        this.forum.voteGate = batch -> { };
        runFor(Duration.ofMinutes(70));
        Assertions.assertEquals(60, this.forum.votes.size());
    }

    @Test
    void anOlderForumLeavesTheVotesWaitingAndIsLoggedOnceUntilAReload() {
        this.forum.takesVotes = false;
        this.queue.add("Notch", "MineRank");
        run();
        this.queue.add("Jeb_", "MineRank");
        Assertions.assertFalse(run());

        Assertions.assertEquals(2, this.queue.size());
        Assertions.assertEquals(1, this.log.count(Level.WARNING));

        this.reporter.forget();
        run();
        Assertions.assertEquals(2, this.log.count(Level.WARNING));
        this.forum.takesVotes = true;
        this.reporter.forget();
        run();
        Assertions.assertEquals(2, this.forum.votes.size());
    }

    @Test
    void aReloadTriesEverythingAgainAtOnce() {
        this.forum.voteGate = batch -> FakeForumApi.failingCall(ForumException.Kind.BAD_RESPONSE).run();
        this.queue.add("Notch", "MineRank");
        run();
        this.forum.voteGate = batch -> { };

        this.reporter.forget();
        run();

        Assertions.assertEquals(0, this.queue.size());
    }

    // Stopping

    @ParameterizedTest
    @ValueSource(ints = {0, 3})
    void stoppingStartsNoLookupAndSendsNothing(int lookupsBefore) {
        addPlayers(5);

        this.reporter.run(() -> this.players.asked.size() >= lookupsBefore);

        Assertions.assertEquals(lookupsBefore, this.players.asked.size());
        Assertions.assertEquals(List.of(), this.forum.voteBatches);
        Assertions.assertEquals(5, this.queue.size());
    }

    @Test
    void aStopDuringALookupIsPassedOnAndIsNoFailure() {
        VoteReporter stopping = new VoteReporter(this.forum, name -> {
            throw new CancellationException("CraftLink is stopping");
        }, this.clock, this.log.logger);
        stopping.queue(this.queue);
        this.queue.add("Notch", "MineRank");

        Assertions.assertThrows(CancellationException.class, () -> stopping.run(KEEP_GOING));
        Assertions.assertEquals(1, this.queue.size());
        Assertions.assertEquals(List.of(), this.log.messages());
    }

    private boolean run() {
        return this.reporter.run(KEEP_GOING);
    }

    /** Runs cycles as the poller would: soon again when more waits, else after 10 seconds. */
    private void runFor(@NotNull Duration time) {
        Instant end = this.clock.now.plus(time);
        while (this.clock.now.isBefore(end)) {
            this.clock.advance(Duration.ofSeconds(run() ? 2 : 10));
        }
    }

    private void addPlayers(int count) {
        for (int i = 0; i < count; i++) {
            this.queue.add("Player" + this.queue.size() + "_" + i, "MineRank");
        }
    }

    private @NotNull List<String> sentNames() {
        return this.forum.votes.values().stream().map(VoteRecord::name).toList();
    }

    private @NotNull List<Integer> batchSizes() {
        return this.forum.voteBatches.stream().map(List::size).toList();
    }

    private static @NotNull UUID playerId(@NotNull String name) {
        return UUID.nameUUIDFromBytes(name.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
    }

    /** Knows every name but {@link #unknown}. A player's own capitals are all of them, unless {@link #shownAs} is set. */
    private final class Players implements PlayerLookup {

        private final List<String> asked = new ArrayList<>();
        private final Set<String> unknown = new HashSet<>();
        private final Set<String> broken = new HashSet<>();
        private String shownAs;
        private boolean down;
        private Duration takes = Duration.ZERO;

        @Override
        public @NotNull Optional<Found> find(@NotNull String typedName) {
            this.asked.add(typedName);
            VoteReporterTest.this.clock.advance(this.takes);
            String name = typedName.toLowerCase(Locale.ROOT);
            if (this.down || this.broken.contains(name)) {
                throw new Unavailable("The database is down", new IllegalStateException());
            }
            return this.unknown.contains(name) ? Optional.empty()
                    : Optional.of(new Found(playerId(name), this.shownAs != null ? this.shownAs : typedName.toUpperCase(Locale.ROOT)));
        }
    }
}
