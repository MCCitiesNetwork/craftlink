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
        Assertions.assertFalse(run());
        this.forum.voteGate = batch -> { };
        this.clock.advance(Duration.ofMinutes(1));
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
        Assertions.assertFalse(run());
        Assertions.assertEquals(1, this.queue.size());

        this.forum.voteGate = batch -> { };
        this.clock.advance(Duration.ofMinutes(1));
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
        run();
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

    /** Such as a firewall that dislikes one site's name: it may answer an error, or drop the connection. */
    @ParameterizedTest
    @EnumSource(value = ForumException.Kind.class, names = "KEY_REJECTED", mode = EnumSource.Mode.EXCLUDE)
    void oneVoteThatSpoilsItsWholeBatchHoldsUpNobodyForLong(ForumException.Kind kind) {
        addPlayers(60);
        this.queue.add("Cursed", "DROP TABLE");
        addPlayers(60);
        refuseSites(kind, "DROP TABLE");

        runFor(Duration.ofMinutes(3));

        Assertions.assertEquals(120, this.forum.votes.size());
        Assertions.assertEquals(List.of("Cursed"), this.queue.waiting().stream().map(PendingVote::typedName).toList());

        int before = this.forum.voteBatches.size();
        this.queue.add("Notch", "MineRank");
        runFor(Duration.ofHours(1));
        Assertions.assertTrue(this.forum.votes.values().stream().anyMatch(vote -> vote.name().equals("NOTCH")));
        Assertions.assertTrue(this.forum.voteBatches.stream().skip(before).allMatch(batch -> batch.size() == 1),
                "the site's votes are never sent with others again");
        Assertions.assertEquals(1, this.log.count(Level.WARNING));
    }

    @Test
    void manyBadVotesOfOneSiteHoldUpTheGoodOnesOnlyUntilTheFirstIsFound() {
        addVotes(300, "Bad");
        addVotes(100, "Good");
        refuseSites(ForumException.Kind.UNREACHABLE, "Bad");

        // 50, 25, 12, 6, 3 and 1 fail, then two full batches go.
        runCycles(8);

        Assertions.assertEquals(100, this.forum.votes.size());
        Assertions.assertEquals(8, this.forum.voteBatches.size());
        Assertions.assertEquals(300, this.queue.size());
    }

    @Test
    void aSecondBadSiteIsFoundTheSameWay() {
        addVotes(100, "Bad");
        addVotes(100, "Worse");
        addVotes(100, "Good");
        refuseSites(ForumException.Kind.BAD_RESPONSE, "Bad", "Worse");

        runCycles(16);

        Assertions.assertEquals(100, this.forum.votes.size());
        Assertions.assertEquals(200, this.queue.size());
    }

    @Test
    void aBadSiteIsAskedAboutLessAndLessOften() {
        addVotes(300, "Bad");
        refuseSites(ForumException.Kind.SERVER_ERROR, "Bad");

        runFor(Duration.ofHours(12));

        // Six to find it, six more in the first hour, then one an hour.
        Assertions.assertTrue(this.forum.voteBatches.size() <= 24, "sent " + this.forum.voteBatches.size());
    }

    @Test
    void sitesThatAllFailedAreAllSentOnceTheForumRecovers() {
        List<String> sites = List.of("One", "Two", "Three");
        for (int i = 0; i < 300; i++) {
            this.queue.add("Player" + i % 10, sites.get(i % 3));
        }
        refuseSites(ForumException.Kind.UNREACHABLE, "One", "Two", "Three");
        runFor(Duration.ofHours(5));
        Assertions.assertEquals(300, this.queue.size());

        this.forum.voteGate = batch -> { };
        runFor(Duration.ofMinutes(65));

        Assertions.assertEquals(300, this.forum.votes.size());
        Assertions.assertEquals(0, this.queue.size());
    }

    @Test
    void oneBadVoteOfAGoodSiteDoesNotBlockTheSite() {
        this.queue.add("Cursed", "MineRank");
        addVotes(120, "MineRank");
        this.forum.voteGate = batch -> {
            if (batch.stream().anyMatch(vote -> vote.name().equals("CURSED"))) {
                throw new ForumException(ForumException.Kind.SERVER_ERROR, "Bug");
            }
        };

        runFor(Duration.ofMinutes(3));

        Assertions.assertEquals(120, this.forum.votes.size());
        Assertions.assertEquals(1, this.queue.size());
        int before = this.forum.voteBatches.size();
        addVotes(120, "MineRank");
        runCycles(6);
        Assertions.assertEquals(240, this.forum.votes.size());
        Assertions.assertTrue(this.forum.voteBatches.size() <= before + 4, "it spoils no more batches");
    }

    @Test
    void aBadVoteDoesNotMakeItsGoodSiteSuspectAgain() {
        this.queue.add("Cursed", "MineRank");
        this.forum.voteGate = batch -> {
            if (batch.stream().anyMatch(vote -> vote.name().equals("CURSED"))) {
                throw new ForumException(ForumException.Kind.SERVER_ERROR, "Bug");
            }
        };
        addVotes(1, "MineRank");
        runFor(Duration.ofMinutes(2));
        int before = this.forum.voteBatches.size();

        for (int minute = 0; minute < 120; minute++) {
            addVotes(5, "MineRank");
            run();
            this.clock.advance(Duration.ofSeconds(30));
            run();
            this.clock.advance(Duration.ofSeconds(30));
        }

        Assertions.assertEquals(1, this.log.count(Level.WARNING));
        Assertions.assertEquals(1, this.queue.size());
        Assertions.assertTrue(this.forum.voteBatches.stream().skip(before)
                .allMatch(batch -> batch.size() == 5 || batch.getFirst().name().equals("CURSED")), "the good ones go together");
    }

    @Test
    void aSiteIsTriedAgainEvenWhileOtherVotesKeepComing() {
        addVotes(1, "Bad");
        refuseSites(ForumException.Kind.BAD_RESPONSE, "Bad");
        run();
        this.forum.voteGate = batch -> { };

        for (int i = 0; i < 20; i++) {
            addVotes(60, "Good");
            run();
            this.clock.advance(Duration.ofSeconds(10));
        }

        Assertions.assertTrue(this.forum.votes.values().stream().anyMatch(vote -> vote.site().equals("Bad")));
    }

    @Test
    void aRejectedKeyIsPassedOnAndSaysNothingAboutTheVotes() {
        this.queue.add("Notch", "MineRank");
        this.forum.voteGate = batch -> FakeForumApi.failingCall(ForumException.Kind.KEY_REJECTED).run();

        Assertions.assertThrows(ForumException.class, this::run);

        this.forum.voteGate = batch -> { };
        run();
        Assertions.assertEquals(0, this.queue.size());
        Assertions.assertEquals(List.of(), this.log.messages());
    }

    @Test
    void aForumThatAsksToBeLeftAloneIsPassedOnButTheBatchStillGetsSmaller() {
        addVotes(40, "MineRank");
        this.forum.voteGate = batch -> {
            throw new ForumException(ForumException.Kind.UNREACHABLE, "429", Duration.ofMinutes(2));
        };

        Assertions.assertEquals(Duration.ofMinutes(2), Assertions.assertThrows(ForumException.class, this::run).retryAfter());
        Assertions.assertThrows(ForumException.class, this::run);

        Assertions.assertEquals(List.of(40, 20), batchSizes());
    }

    @Test
    void theLogNamesTheSiteWithoutItsControlCharacters() {
        this.queue.add("Notch", "Mine\nRank");
        refuseSites(ForumException.Kind.BAD_RESPONSE, "Mine\nRank");

        run();

        Assertions.assertTrue(this.log.last().contains("Mine?Rank"), this.log.last());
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

    /** Runs cycles 10 seconds apart. */
    private void runCycles(int count) {
        for (int i = 0; i < count; i++) {
            run();
            this.clock.advance(Duration.ofSeconds(10));
        }
    }

    private void refuseSites(ForumException.@NotNull Kind kind, @NotNull String... sites) {
        this.forum.voteGate = batch -> {
            if (batch.stream().anyMatch(vote -> List.of(sites).contains(vote.site()))) {
                throw new ForumException(kind, "Blocked");
            }
        };
    }

    /** Votes of ten players, so that one cycle looks them all up. */
    private void addVotes(int count, @NotNull String site) {
        for (int i = 0; i < count; i++) {
            this.queue.add("Player" + i % 10, site);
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
