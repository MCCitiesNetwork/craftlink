package com.minecraftcitiesnetwork.craftlink.link;

import com.minecraftcitiesnetwork.craftlink.FakeForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.LinkCode;
import com.minecraftcitiesnetwork.craftlink.forum.LinkCodeOutcome;
import com.minecraftcitiesnetwork.craftlink.poll.ConnectionStatus;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class LinkServiceTest {

    private static final UUID PLAYER = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");

    private final FakeForumApi forum = new FakeForumApi();

    @Test
    void aConnectedServerGetsTheLinkUrl() {
        this.forum.linkCode = () -> CompletableFuture.completedFuture(
                new LinkCodeOutcome.Issued(new LinkCode("https://forum/craftlink/link/abc/", 1L)));

        LinkResult result = service(ConnectionStatus.State.CONNECTED).requestLink(PLAYER, "Notch").join();

        Assertions.assertEquals(new LinkResult.Issued("https://forum/craftlink/link/abc/"), result);
    }

    @Test
    void anAlreadyLinkedPlayerIsToldTheirForumName() {
        this.forum.linkCode = () -> CompletableFuture.completedFuture(new LinkCodeOutcome.AlreadyLinked("Steve"));

        Assertions.assertEquals(new LinkResult.AlreadyLinked("Steve"),
                service(ConnectionStatus.State.CONNECTED).requestLink(PLAYER, "Notch").join());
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
        this.forum.linkCode = () -> FakeForumApi.failing(ForumException.Kind.UNREACHABLE);

        Assertions.assertInstanceOf(LinkResult.Unreachable.class,
                service(ConnectionStatus.State.NOT_CONNECTED).requestLink(PLAYER, "Notch").join());
    }

    @Test
    void aServerErrorIsUnreachable() {
        this.forum.linkCode = () -> FakeForumApi.failing(ForumException.Kind.SERVER_ERROR);

        Assertions.assertInstanceOf(LinkResult.Unreachable.class,
                service(ConnectionStatus.State.CONNECTED).requestLink(PLAYER, "Notch").join());
    }

    @Test
    void aBadResponseIsUnavailable() {
        this.forum.linkCode = () -> FakeForumApi.failing(ForumException.Kind.BAD_RESPONSE);

        Assertions.assertInstanceOf(LinkResult.Unavailable.class,
                service(ConnectionStatus.State.CONNECTED).requestLink(PLAYER, "Notch").join());
    }

    private @NotNull LinkService service(ConnectionStatus.@NotNull State state) {
        return new LinkService(this.forum, () -> state);
    }
}
