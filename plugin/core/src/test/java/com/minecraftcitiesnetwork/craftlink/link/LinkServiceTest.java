package com.minecraftcitiesnetwork.craftlink.link;

import com.minecraftcitiesnetwork.craftlink.FakeForumApi;
import com.minecraftcitiesnetwork.craftlink.RecordingLog;
import com.minecraftcitiesnetwork.craftlink.Stopping;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.LinkCodeOutcome;
import com.minecraftcitiesnetwork.craftlink.poll.ConnectionStatus;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntSupplier;
import java.util.stream.IntStream;
import java.util.logging.Level;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class LinkServiceTest {

    private static final UUID PLAYER = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");

    private final FakeForumApi forum = new FakeForumApi();
    private final RecordingLog log = new RecordingLog();
    // For the limit tests: a thread per request, as on a server, and a forum that holds each request until released.
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    private final CountDownLatch release = new CountDownLatch(1);
    private final AtomicInteger asking = new AtomicInteger();
    private final AtomicInteger mostAskingAtOnce = new AtomicInteger();
    private final AtomicInteger asked = new AtomicInteger();

    @AfterEach
    void stopThreads() {
        this.release.countDown();
        this.threads.shutdownNow();
    }

    @Test
    void aConnectedServerGetsTheLinkUrl() {
        this.forum.linkCode = () -> new LinkCodeOutcome.Issued("https://forum/craftlink/link/abc/");

        LinkResult result = service(ConnectionStatus.State.CONNECTED).requestLink(PLAYER, "Notch").join();

        Assertions.assertEquals(new LinkResult.Issued("https://forum/craftlink/link/abc/"), result);
    }

    @Test
    void anAlreadyLinkedPlayerIsToldTheirForumName() {
        this.forum.linkCode = () -> new LinkCodeOutcome.AlreadyLinked("Steve");

        Assertions.assertEquals(new LinkResult.AlreadyLinked("Steve"),
                service(ConnectionStatus.State.CONNECTED).requestLink(PLAYER, "Notch").join());
    }

    @Test
    void theRequestRunsOnTheRequestExecutorNotTheCaller() {
        this.forum.linkCode = () -> new LinkCodeOutcome.AlreadyLinked("Steve");
        List<Runnable> queued = new ArrayList<>();
        CompletableFuture<LinkResult> result = service(ConnectionStatus.State.CONNECTED, queued::add).requestLink(PLAYER, "Notch");

        Assertions.assertFalse(result.isDone());
        Assertions.assertEquals(0, this.forum.linkCodeCalls);
        queued.forEach(Runnable::run);
        Assertions.assertEquals(new LinkResult.AlreadyLinked("Steve"), result.join());
    }

    @Test
    void aSecondLinkWhileOneIsWaitingSharesItAndALaterOneAsksAgain() {
        this.forum.linkCode = () -> new LinkCodeOutcome.AlreadyLinked("Steve");
        List<Runnable> queued = new ArrayList<>();
        LinkService links = service(ConnectionStatus.State.CONNECTED, queued::add);

        CompletableFuture<LinkResult> first = links.requestLink(PLAYER, "Notch");
        CompletableFuture<LinkResult> again = links.requestLink(PLAYER, "Notch");

        Assertions.assertSame(first, again);
        Assertions.assertEquals(1, queued.size(), "one request in flight per player");
        queued.forEach(Runnable::run);
        Assertions.assertEquals(1, this.forum.linkCodeCalls);

        links.requestLink(PLAYER, "Notch");
        Assertions.assertEquals(2, queued.size(), "once answered, a new /link asks again");
    }

    @Test
    void aRejectedKeyIsUnavailableWithoutAskingTheForum() {
        Assertions.assertInstanceOf(LinkResult.Unavailable.class,
                service(ConnectionStatus.State.KEY_REJECTED).requestLink(PLAYER, "Notch").join());
        Assertions.assertEquals(0, this.forum.linkCodeCalls);
    }

    @Test
    void aVersionMismatchIsUnavailableWithoutAskingTheForum() {
        Assertions.assertInstanceOf(LinkResult.Unavailable.class,
                service(ConnectionStatus.State.VERSION_MISMATCH).requestLink(PLAYER, "Notch").join());
        Assertions.assertEquals(0, this.forum.linkCodeCalls);
    }

    @Test
    void anUnreachableForumIsUnreachable() {
        this.forum.linkCode = FakeForumApi.failing(ForumException.Kind.UNREACHABLE);

        Assertions.assertInstanceOf(LinkResult.Unreachable.class,
                service(ConnectionStatus.State.NOT_CONNECTED).requestLink(PLAYER, "Notch").join());
    }

    @Test
    void aServerErrorIsUnreachable() {
        this.forum.linkCode = FakeForumApi.failing(ForumException.Kind.SERVER_ERROR);

        Assertions.assertInstanceOf(LinkResult.Unreachable.class,
                service(ConnectionStatus.State.CONNECTED).requestLink(PLAYER, "Notch").join());
    }

    @Test
    void anUnexpectedErrorIsLoggedAndThePlayerStillGetsAnAnswer() {
        this.forum.linkCode = () -> {
            throw new IllegalStateException("a bug");
        };

        Assertions.assertInstanceOf(LinkResult.Unavailable.class,
                service(ConnectionStatus.State.CONNECTED).requestLink(PLAYER, "Notch").join());
        Assertions.assertEquals(1, this.log.count(Level.SEVERE));
    }

    @Test
    void aStopWhileARequestIsInFlightFailsItQuietly() {
        this.forum.linkCode = () -> {
            throw Stopping.now();
        };

        CompletableFuture<LinkResult> result = service(ConnectionStatus.State.CONNECTED).requestLink(PLAYER, "Notch");

        CompletionException failed = Assertions.assertThrows(CompletionException.class, result::join);
        Assertions.assertInstanceOf(CancellationException.class, failed.getCause());
        Assertions.assertEquals(0, this.log.count(Level.SEVERE), "a stop isn't a bug");
    }

    @Test
    void aBadResponseIsUnavailable() {
        this.forum.linkCode = FakeForumApi.failing(ForumException.Kind.BAD_RESPONSE);

        Assertions.assertInstanceOf(LinkResult.Unavailable.class,
                service(ConnectionStatus.State.CONNECTED).requestLink(PLAYER, "Notch").join());
    }

    @Test
    void noMoreThanTheLimitAskTheForumAtOnceAndTheRestTakeTheirTurn() throws Exception {
        holdEveryRequest();
        LinkService links = limited(() -> 2, Duration.ofSeconds(30));

        List<CompletableFuture<LinkResult>> results = IntStream.range(0, 5)
                .mapToObj(i -> links.requestLink(UUID.randomUUID(), "p" + i)).toList();
        awaitAsking(2);
        Thread.sleep(200);
        Assertions.assertEquals(2, this.asking.get(), "the others wait for a free slot");

        this.release.countDown();
        for (CompletableFuture<LinkResult> result : results) {
            Assertions.assertInstanceOf(LinkResult.AlreadyLinked.class, result.get(10, TimeUnit.SECONDS));
        }
        Assertions.assertEquals(5, this.asked.get());
        Assertions.assertEquals(2, this.mostAskingAtOnce.get());
    }

    @Test
    void aRequestThatGetsNoSlotInTimeIsUnreachableWithoutAskingTheForum() throws Exception {
        holdEveryRequest();
        LinkService links = limited(() -> 1, Duration.ZERO);
        links.requestLink(UUID.randomUUID(), "First");
        awaitAsking(1);

        LinkResult second = links.requestLink(PLAYER, "Notch").get(10, TimeUnit.SECONDS);

        Assertions.assertInstanceOf(LinkResult.Unreachable.class, second);
        Assertions.assertEquals(1, this.asked.get());
    }

    @Test
    void aNewLimitAppliesToTheNextRequestWithoutWaitingForOldOnes() throws Exception {
        holdEveryRequest();
        int[] limit = {1};
        LinkService links = limited(() -> limit[0], Duration.ZERO);
        links.requestLink(UUID.randomUUID(), "First");
        awaitAsking(1);

        limit[0] = 2;
        links.requestLink(PLAYER, "Notch");

        awaitAsking(2);
    }

    private void holdEveryRequest() {
        this.forum.linkCode = () -> {
            this.asked.incrementAndGet();
            this.mostAskingAtOnce.accumulateAndGet(this.asking.incrementAndGet(), Math::max);
            try {
                this.release.await();
            } catch (InterruptedException ex) {
                throw Stopping.interrupted(ex);
            } finally {
                this.asking.decrementAndGet();
            }
            return new LinkCodeOutcome.AlreadyLinked("Steve");
        };
    }

    private void awaitAsking(int count) throws InterruptedException {
        long giveUp = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (this.asking.get() < count) {
            Assertions.assertTrue(System.nanoTime() < giveUp, "only " + this.asking.get() + " of " + count + " asked");
            Thread.sleep(5);
        }
    }

    private @NotNull LinkService limited(@NotNull IntSupplier limit, @NotNull Duration slotWait) {
        return new LinkService(this.forum, () -> ConnectionStatus.State.CONNECTED, this.threads, limit, slotWait,
                this.log.logger);
    }

    private @NotNull LinkService service(ConnectionStatus.@NotNull State state) {
        // Runnable::run: the request runs inline, so the future is complete on return.
        return service(state, Runnable::run);
    }

    private @NotNull LinkService service(ConnectionStatus.@NotNull State state, @NotNull Executor requests) {
        return new LinkService(this.forum, () -> state, requests, () -> 8, Duration.ZERO, this.log.logger);
    }
}
