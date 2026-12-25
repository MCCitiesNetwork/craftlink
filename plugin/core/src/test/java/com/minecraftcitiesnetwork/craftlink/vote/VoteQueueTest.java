package com.minecraftcitiesnetwork.craftlink.vote;

import com.minecraftcitiesnetwork.craftlink.MutableClock;
import com.minecraftcitiesnetwork.craftlink.RecordingLog;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.stream.Stream;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Timeout(30)
class VoteQueueTest {

    private static final UUID NOTCH = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");
    private static final Instant NOW = Instant.ofEpochSecond(1_798_162_345);
    private static final String ONE_VOTE = "{\"id\": \"3f0c2a52-7f0e-4c53-9d0a-5b8f0f7f6c11\", \"name\": \"Notch\", "
            + "\"site\": \"MineRank\", \"voted_at\": 1798162300}";

    @TempDir
    Path folder;

    private final MutableClock clock = new MutableClock(NOW);
    private final RecordingLog log = new RecordingLog();
    private final ScheduledExecutorService writer = VoteQueue.writer();
    private final List<VoteQueue> opened = new ArrayList<>();

    // Anything still writing would put a file in the folder while JUnit deletes it.
    @AfterEach
    void waitForTheWriters() throws InterruptedException {
        this.opened.forEach(VoteQueue::close);
        this.writer.shutdownNow();
        Assertions.assertTrue(this.writer.awaitTermination(10, TimeUnit.SECONDS));
    }

    @Test
    void aVoteWaitsWithItsOwnIdAndTheServersTime() {
        VoteQueue queue = open();
        queue.add(" notch ", " MineRank ");
        queue.add("Jeb_", "MineRank");

        List<PendingVote> waiting = queue.waiting();
        Assertions.assertEquals(2, waiting.size());
        PendingVote first = waiting.getFirst();
        Assertions.assertEquals(new PendingVote(first.id(), "notch", "MineRank", NOW, null, null), first);
        Assertions.assertNotEquals(first.id(), waiting.get(1).id());
        Assertions.assertEquals(NOW, queue.lastReceived());
    }

    @Test
    void anImpossibleNameOrABlankSiteIsNotKept() {
        VoteQueue queue = open();
        queue.add("two words", "MineRank");
        queue.add("Notch", " ");
        queue.add(null, null);

        Assertions.assertEquals(0, queue.size());
        Assertions.assertNull(queue.lastReceived());
    }

    @Test
    void votesSurviveARestartInOrderWithWhatWasFound() {
        VoteQueue queue = open();
        queue.add("notch", "MineRank");
        queue.add("Jeb_", "Ünïcode \uD83D\uDE00 \"site\"");
        queue.found(queue.waiting().getFirst().id(), NOTCH, "Notch");
        List<PendingVote> before = queue.waiting();
        queue.close();

        VoteQueue restarted = open();
        restarted.close();

        Assertions.assertEquals("Notch", before.getFirst().playerName());
        Assertions.assertEquals(before, restarted.waiting());
        Assertions.assertEquals(NOW, restarted.lastReceived());
        Assertions.assertEquals(List.of(), this.log.messages());
    }

    @Test
    void whatTheForumTookIsGoneAfterARestartAndTheLastVotesTimeIsKept() {
        VoteQueue queue = open();
        queue.add("Notch", "MineRank");
        queue.remove(List.of(queue.waiting().getFirst().id()));
        queue.close();

        VoteQueue restarted = open();
        restarted.close();

        Assertions.assertEquals(0, restarted.size());
        Assertions.assertEquals(NOW, restarted.lastReceived());
    }

    @Test
    void theFileIsWrittenWithoutAClose() throws Exception {
        VoteQueue queue = new VoteQueue(file(), this.writer, Duration.ofMillis(20), this.clock, this.log.logger);
        queue.add("Notch", "MineRank");

        // Behind the write in the same line.
        this.writer.submit(() -> { }).get(10, TimeUnit.SECONDS);

        Assertions.assertTrue(Files.readString(file()).contains("MineRank"));
        Assertions.assertEquals(List.of("votes.json"), files());
    }

    @Test
    void addingWaitsForNoFileAndAVoteBeforeTheFileIsReadLosesNothing() throws Exception {
        Files.writeString(file(), "{\"votes\": [" + ONE_VOTE + "]}");
        CountDownLatch slowDisk = new CountDownLatch(1);
        this.writer.execute(() -> {
            try {
                slowDisk.await();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });
        VoteQueue queue = new VoteQueue(file(), this.writer, Duration.ofMillis(20), this.clock, this.log.logger);

        queue.add("Jeb_", "MineRank");
        Assertions.assertEquals(List.of("Jeb_"), names(queue));
        slowDisk.countDown();
        queue.close();

        Assertions.assertEquals(List.of("Notch", "Jeb_"), names(queue), "the older vote is first");
        Assertions.assertEquals(NOW, queue.lastReceived());
        VoteQueue restarted = open();
        restarted.close();
        Assertions.assertEquals(List.of("Notch", "Jeb_"), names(restarted));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "{\"votes\": [{\"id\": \"3f0c",
            "[]",
            "{}",
            "{\"votes\": [{\"id\": \"x\", \"name\": \"Notch\", \"site\": \"MineRank\", \"voted_at\": 1798162300}]}",
            "{\"votes\": [{\"name\": \"Notch\"}]}",
            "{\"votes\": [7]}",
    })
    void aDamagedFileIsKeptBesideTheNewOneAndLoggedOnce(String content) throws IOException {
        Files.writeString(file(), content);

        VoteQueue queue = open();
        queue.add("Notch", "MineRank");
        queue.close();

        Assertions.assertEquals(1, this.log.records.size());
        Assertions.assertEquals(Level.SEVERE, this.log.records.getFirst().getLevel());
        List<String> files = files();
        Assertions.assertEquals(2, files.size(), files.toString());
        String kept = files.stream().filter(name -> !name.equals("votes.json")).findFirst().orElseThrow();
        Assertions.assertTrue(this.log.last().contains(kept));
        Assertions.assertEquals(content, Files.readString(this.folder.resolve(kept)));

        VoteQueue restarted = open();
        restarted.close();
        Assertions.assertEquals(List.of("Notch"), names(restarted));
        Assertions.assertEquals(1, this.log.records.size(), "the new file is fine");
    }

    @Test
    void aSecondDamagedFileDoesNotReplaceTheFirst() throws IOException {
        for (String content : List.of("first", "second")) {
            Files.writeString(file(), content);
            open().close();
        }

        Assertions.assertEquals(2, files().stream().filter(name -> !name.equals("votes.json")).count());
    }

    @Test
    void aFileThatCantBeReadIsNeverOverwritten() throws IOException {
        // A folder can't be read as a file.
        Files.createDirectories(file().resolve("inside"));

        VoteQueue queue = open();
        queue.add("Notch", "MineRank");
        queue.close();

        Assertions.assertEquals(List.of("Notch"), names(queue), "votes still count until the server stops");
        Assertions.assertTrue(Files.isDirectory(file().resolve("inside")));
        Assertions.assertEquals(1, this.log.records.size());
    }

    @Test
    void aFileThatCanBeReadLaterIsReadThenAndSavingStarts() throws Exception {
        Files.createDirectory(file());
        VoteQueue queue = new VoteQueue(file(), this.writer, Duration.ofMillis(20), this.clock, this.log.logger);
        queue.add("Jeb_", "MineRank");
        Thread.sleep(100);
        Assertions.assertTrue(Files.isDirectory(file()));

        // On the writer's thread, so that it never looks while there is no file.
        this.writer.submit(() -> {
            Files.delete(file());
            return Files.writeString(file(), "{\"votes\": [" + ONE_VOTE + "]}");
        }).get(10, TimeUnit.SECONDS);

        eventually(() -> names(queue).equals(List.of("Notch", "Jeb_")));
        eventually(() -> Files.readString(file()).contains("Jeb_"));
        Assertions.assertTrue(Files.readString(file()).contains("Notch"));
        Assertions.assertEquals(1, this.log.records.size());
    }

    @Test
    void closingReadsAnUnreadFileOnceMore() throws Exception {
        Files.createDirectory(file());
        VoteQueue queue = new VoteQueue(file(), this.writer, Duration.ofMinutes(1), this.clock, this.log.logger);
        queue.add("Jeb_", "MineRank");
        this.writer.submit(() -> { }).get(10, TimeUnit.SECONDS);
        Assertions.assertEquals(1, this.log.records.size(), "it couldn't be read yet");
        Files.delete(file());

        queue.close();

        Assertions.assertTrue(Files.readString(file()).contains("Jeb_"));
    }

    @Test
    void unknownFieldsAreIgnored() throws IOException {
        Files.writeString(file(), "{\"format\": 2, \"votes\": [" + ONE_VOTE.replace("}", ", \"extra\": [1]}") + "]}");

        VoteQueue queue = open();
        queue.close();

        Assertions.assertEquals(List.of("Notch"), names(queue));
        Assertions.assertEquals(List.of(), this.log.messages());
    }

    @Test
    void aFailedWriteIsLoggedOnceAndTriedAgainUntilItWorks() throws Exception {
        Path blocked = this.folder.resolve("blocked");
        VoteQueue queue = new VoteQueue(blocked.resolve("votes.json"), this.writer, Duration.ofMillis(20), this.clock, this.log.logger);
        this.writer.submit(() -> { }).get(10, TimeUnit.SECONDS);
        Files.writeString(blocked, "a file where the folder should be");
        queue.add("Notch", "MineRank");
        eventually(() -> this.log.count(Level.SEVERE) == 1);
        Thread.sleep(100);

        Files.delete(blocked);

        eventually(() -> Files.exists(blocked.resolve("votes.json")));
        Assertions.assertTrue(Files.readString(blocked.resolve("votes.json")).contains("Notch"));
        Assertions.assertEquals(1, this.log.count(Level.SEVERE));
    }

    @Test
    void closingDoesNotWaitForTheNextTry() throws IOException {
        Files.createDirectory(file());
        VoteQueue queue = open();
        queue.add("Notch", "MineRank");

        long started = System.nanoTime();
        queue.close();

        Assertions.assertTrue(Duration.ofNanos(System.nanoTime() - started).toSeconds() < 5);
        Assertions.assertFalse(this.log.messages().stream().anyMatch(message -> message.contains("too long")));
    }

    @Test
    void pastTheLimitTheOldestAreDroppedWithOneWarning() {
        VoteQueue queue = open();
        for (int i = 0; i < VoteQueue.LIMIT + 3; i++) {
            queue.add("Player" + i, "MineRank");
        }

        Assertions.assertEquals(10_000, queue.size());
        Assertions.assertEquals("Player3", queue.waiting().getFirst().typedName());
        Assertions.assertEquals(1, this.log.count(Level.WARNING));
        queue.close();
    }

    @Test
    void aVoteOlderThanThirtyDaysIsDropped() {
        VoteQueue queue = open();
        queue.add("Notch", "MineRank");
        this.clock.advance(Duration.ofDays(1));
        queue.add("Jeb_", "MineRank");

        this.clock.advance(Duration.ofDays(29));
        queue.tidy();
        Assertions.assertEquals(2, queue.size(), "thirty days old exactly");
        this.clock.advance(Duration.ofSeconds(1));
        queue.tidy();

        Assertions.assertEquals(List.of("Jeb_"), names(queue));
        Assertions.assertEquals(1, this.log.count(Level.WARNING));
        queue.close();
    }

    @Test
    void votesAddedFromManyThreadsAllArrive() throws Exception {
        VoteQueue queue = open();
        try (ExecutorService sites = Executors.newFixedThreadPool(8)) {
            for (int i = 0; i < 800; i++) {
                String name = "Player" + i;
                sites.execute(() -> queue.add(name, "MineRank"));
            }
        }
        queue.close();

        VoteQueue restarted = open();
        restarted.close();
        Assertions.assertEquals(800, restarted.size());
    }

    /** Fails through the class's time limit when it never becomes so. A file may be missing for a moment. */
    private static void eventually(@NotNull Callable<Boolean> condition) throws Exception {
        while (true) {
            try {
                if (condition.call()) {
                    return;
                }
            } catch (IOException notYet) {
                // Asked again below.
            }
            Thread.sleep(5);
        }
    }

    private @NotNull VoteQueue open() {
        VoteQueue queue = VoteQueue.open(file(), this.clock, this.log.logger);
        this.opened.add(queue);
        return queue;
    }

    private @NotNull Path file() {
        return this.folder.resolve("votes.json");
    }

    private @NotNull List<String> files() throws IOException {
        try (Stream<Path> found = Files.list(this.folder)) {
            return found.map(path -> path.getFileName().toString()).sorted().toList();
        }
    }

    private static @NotNull List<String> names(@NotNull VoteQueue queue) {
        return queue.waiting().stream().map(PendingVote::typedName).toList();
    }
}
