package com.minecraftcitiesnetwork.craftlink.appeal;

import com.minecraftcitiesnetwork.craftlink.FakeForumApi;
import com.minecraftcitiesnetwork.craftlink.MutableClock;
import com.minecraftcitiesnetwork.craftlink.RecordingLog;
import com.minecraftcitiesnetwork.craftlink.Stopping;
import com.minecraftcitiesnetwork.craftlink.forum.AppealCode;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.poll.ConnectionStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class AppealCodesTest {

    private static final UUID PLAYER = new UUID(7, 7);
    private static final AppealCode CODE = new AppealCode("https://forum.example.com/appeals/", "KXWT-4H7R");
    private static final Duration LIMIT = Duration.ofSeconds(3);

    private final FakeForumApi forum = new FakeForumApi();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-01T12:00:00Z"));
    private final RecordingLog log = new RecordingLog();
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    private final AtomicInteger lookups = new AtomicInteger();
    private volatile ConnectionStatus connection = connection(ConnectionStatus.State.CONNECTED, false);
    private final AppealCodes codes = new AppealCodes(this.forum, () -> this.connection, this.threads, this.clock, this.log.logger);

    AppealCodesTest() {
        this.forum.appealCode = () -> Optional.of(CODE);
    }

    @AfterEach
    void stopThreads() {
        this.threads.shutdownNow();
    }

    @Test
    void aPlayerWithABanOfTheirOwnGetsACode() {
        Assertions.assertEquals(Optional.of(CODE), ask(PLAYER, true));
        Assertions.assertEquals(List.of(PLAYER), this.forum.appealCodeRequests);
    }

    @Test
    void withoutABanOfTheirOwnTheForumIsNotAsked() {
        Assertions.assertEquals(Optional.empty(), ask(PLAYER, false));
        Assertions.assertEquals(List.of(), this.forum.appealCodeRequests);
    }

    @Test
    void anAnswerIsRememberedForThirtySeconds() {
        ask(PLAYER, true);
        this.clock.advance(Duration.ofSeconds(29));
        Assertions.assertEquals(Optional.of(CODE), ask(PLAYER, true));
        Assertions.assertEquals(1, this.forum.appealCodeRequests.size());
        Assertions.assertEquals(1, this.lookups.get());

        this.clock.advance(Duration.ofSeconds(1));
        ask(PLAYER, true);
        Assertions.assertEquals(2, this.forum.appealCodeRequests.size());
    }

    @Test
    void anotherPlayerIsAskedForSeparately() {
        ask(PLAYER, false);

        Assertions.assertEquals(Optional.of(CODE), ask(UUID.randomUUID(), true));
    }

    @Test
    void thatABanIsNotTheirOwnIsRememberedToo() {
        ask(PLAYER, false);
        ask(PLAYER, false);

        Assertions.assertEquals(1, this.lookups.get());
    }

    @Test
    void offIsRememberedForFiveMinutesForEveryone() {
        this.forum.appealCode = Optional::empty;
        ask(PLAYER, true);
        this.forum.appealCode = () -> Optional.of(CODE);

        this.clock.advance(Duration.ofMinutes(5).minusSeconds(1));
        Assertions.assertEquals(Optional.empty(), ask(UUID.randomUUID(), true));
        Assertions.assertEquals(1, this.lookups.get());

        this.clock.advance(Duration.ofSeconds(1));
        Assertions.assertEquals(Optional.of(CODE), ask(PLAYER, true));
    }

    @Test
    void aReloadForgetsWhatTheForumSaid() {
        this.forum.appealCode = Optional::empty;
        ask(PLAYER, true);
        this.forum.appealCode = () -> Optional.of(CODE);

        this.codes.forget();

        Assertions.assertEquals(Optional.of(CODE), ask(PLAYER, true));
    }

    @Test
    void aForumKnownToBeDownIsNotAsked() {
        for (ConnectionStatus down : List.of(connection(ConnectionStatus.State.NOT_CONNECTED, false),
                connection(ConnectionStatus.State.KEY_REJECTED, false), connection(ConnectionStatus.State.CONNECTED, true))) {
            this.connection = down;
            Assertions.assertEquals(Optional.empty(), ask(PLAYER, true));
        }
        Assertions.assertEquals(0, this.lookups.get());

        this.connection = connection(ConnectionStatus.State.CONNECTED, false);
        Assertions.assertEquals(Optional.of(CODE), ask(PLAYER, true), "that wasn't an answer, so it isn't remembered");
    }

    @Test
    void theFifthAtOnceGetsNothingWithoutWaiting() throws InterruptedException {
        CountDownLatch looking = new CountDownLatch(4);
        CountDownLatch go = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(4);
        for (int i = 0; i < 4; i++) {
            UUID player = new UUID(1, i);
            Thread.ofVirtual().start(() -> {
                this.codes.forBanned(player, "Notch", () -> {
                    looking.countDown();
                    return waitFor(go);
                }, Duration.ofSeconds(20));
                finished.countDown();
            });
        }
        Assertions.assertTrue(looking.await(5, TimeUnit.SECONDS));

        long start = System.nanoTime();
        Assertions.assertEquals(Optional.empty(), ask(PLAYER, true));
        Assertions.assertTrue(System.nanoTime() - start < LIMIT.toNanos() / 2);
        Assertions.assertEquals(0, this.lookups.get());

        go.countDown();
        Assertions.assertTrue(finished.await(5, TimeUnit.SECONDS));
        assertAPlaceIsFree();
    }

    @Test
    void aSlowLookupAndASlowForumShareOneLimit() {
        Duration limit = Duration.ofMillis(600);
        this.forum.appealCode = () -> {
            sleep(400);
            return Optional.of(CODE);
        };

        long start = System.nanoTime();
        Optional<AppealCode> answer = this.codes.forBanned(PLAYER, "Notch", () -> {
            sleep(400);
            return true;
        }, limit);

        Duration took = Duration.ofNanos(System.nanoTime() - start);
        Assertions.assertEquals(Optional.empty(), answer);
        Assertions.assertTrue(took.compareTo(Duration.ofMillis(780)) < 0, "took " + took);
    }

    @Test
    void aLookupThatIsTooLateIsStoppedAndGivesItsPlaceBack() throws InterruptedException {
        CountDownLatch interrupted = new CountDownLatch(4);
        for (int i = 0; i < 4; i++) {
            Assertions.assertEquals(Optional.empty(), this.codes.forBanned(new UUID(1, i), "Notch", () -> {
                try {
                    Thread.sleep(20_000);
                } catch (InterruptedException ex) {
                    interrupted.countDown();
                    throw Stopping.interrupted(ex);
                }
                return true;
            }, Duration.ofMillis(50)));
        }

        Assertions.assertTrue(interrupted.await(5, TimeUnit.SECONDS));
        assertAPlaceIsFree();
    }

    @Test
    void anythingThatGoesWrongGivesNothingAndIsNotRemembered() {
        List<Supplier<Boolean>> lookups = List.of(
                () -> {
                    throw new IllegalStateException("bug");
                },
                () -> {
                    throw new NoClassDefFoundError("gone");
                },
                () -> {
                    throw Stopping.now();
                });
        for (Supplier<Boolean> lookup : lookups) {
            Assertions.assertEquals(Optional.empty(), this.codes.forBanned(PLAYER, "Notch", lookup, LIMIT));
        }
        for (ForumException.Kind kind : ForumException.Kind.values()) {
            this.forum.appealCode = FakeForumApi.failing(kind);
            Assertions.assertEquals(Optional.empty(), ask(PLAYER, true));
        }
        this.forum.appealCode = () -> Optional.of(CODE);

        Assertions.assertEquals(Optional.of(CODE), ask(PLAYER, true));
        Assertions.assertEquals(1, this.log.records.size(), "a bug is logged once, not for every join");
    }

    @Test
    void aRefusedLookupGivesNothingAndGivesItsPlaceBack() {
        AtomicInteger asked = new AtomicInteger();
        AppealCodes refusing = new AppealCodes(this.forum, () -> this.connection, task -> {
            if (asked.incrementAndGet() <= 4) {
                throw new RejectedExecutionException("shut down");
            }
            task.run();
        }, this.clock, this.log.logger);

        for (int i = 0; i < 4; i++) {
            Assertions.assertEquals(Optional.empty(), refusing.forBanned(PLAYER, "Notch", () -> true, LIMIT));
        }
        Assertions.assertEquals(Optional.of(CODE), refusing.forBanned(PLAYER, "Notch", () -> true, LIMIT));
        Assertions.assertEquals(0, this.log.records.size());
    }

    @Test
    void anInterruptedLoginGetsNothingAndKeepsItsInterrupt() {
        // Held open: a lookup that has already finished is answered, interrupted or not.
        CountDownLatch never = new CountDownLatch(1);
        Thread.currentThread().interrupt();

        Optional<AppealCode> answer = this.codes.forBanned(PLAYER, "Notch", () -> waitFor(never), LIMIT);

        Assertions.assertTrue(Thread.interrupted(), "kept, and cleared here for the next test");
        Assertions.assertEquals(Optional.empty(), answer);
    }

    /** Places come back just after the answer, on another thread. */
    private void assertAPlaceIsFree() {
        Assertions.assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            while (ask(PLAYER, true).isEmpty()) {
                Thread.sleep(5);
            }
        });
    }

    private @NotNull Optional<AppealCode> ask(@NotNull UUID player, boolean ownBan) {
        return this.codes.forBanned(player, "Notch", () -> {
            this.lookups.incrementAndGet();
            return ownBan;
        }, LIMIT);
    }

    private static boolean waitFor(@NotNull CountDownLatch latch) {
        try {
            return latch.await(20, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            throw Stopping.interrupted(ex);
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            throw Stopping.interrupted(ex);
        }
    }

    private static @NotNull ConnectionStatus connection(ConnectionStatus.@NotNull State state, boolean backingOff) {
        return new ConnectionStatus(state, "Survival", null, 10, backingOff, null);
    }
}
