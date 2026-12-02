package com.minecraftcitiesnetwork.craftlink.link;

import com.minecraftcitiesnetwork.craftlink.FakeForumApi;
import com.minecraftcitiesnetwork.craftlink.RecordingLog;
import com.minecraftcitiesnetwork.craftlink.Stopping;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.LinkCodeOutcome;
import com.minecraftcitiesnetwork.craftlink.poll.ConnectionStatus;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.logging.Level;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class LinkServiceTest {

    private static final UUID PLAYER = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");

    private final FakeForumApi forum = new FakeForumApi();
    private final RecordingLog log = new RecordingLog();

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
        CompletableFuture<LinkResult> result = new LinkService(this.forum, () -> ConnectionStatus.State.CONNECTED,
                queued::add, this.log.logger).requestLink(PLAYER, "Notch");

        Assertions.assertFalse(result.isDone());
        Assertions.assertEquals(0, this.forum.linkCodeCalls);
        queued.forEach(Runnable::run);
        Assertions.assertEquals(new LinkResult.AlreadyLinked("Steve"), result.join());
    }

    @Test
    void aSecondLinkWhileOneIsWaitingSharesItAndALaterOneAsksAgain() {
        this.forum.linkCode = () -> new LinkCodeOutcome.AlreadyLinked("Steve");
        List<Runnable> queued = new ArrayList<>();
        LinkService links = new LinkService(this.forum, () -> ConnectionStatus.State.CONNECTED, queued::add,
                this.log.logger);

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
            throw Stopping.interrupted(new InterruptedException());
        };

        CompletableFuture<LinkResult> result = service(ConnectionStatus.State.CONNECTED).requestLink(PLAYER, "Notch");

        Assertions.assertTrue(Thread.interrupted(), "the interrupt is kept");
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

    private @NotNull LinkService service(ConnectionStatus.@NotNull State state) {
        // Runnable::run: the request runs inline, so the future is complete on return.
        return new LinkService(this.forum, () -> state, Runnable::run, this.log.logger);
    }
}
