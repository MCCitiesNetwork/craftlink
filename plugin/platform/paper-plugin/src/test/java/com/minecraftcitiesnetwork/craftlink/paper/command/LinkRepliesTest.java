package com.minecraftcitiesnetwork.craftlink.paper.command;

import com.minecraftcitiesnetwork.craftlink.link.LinkResult;
import com.minecraftcitiesnetwork.craftlink.paper.TestFiles;
import com.minecraftcitiesnetwork.craftlink.paper.message.MessageKeys;
import com.minecraftcitiesnetwork.pluginInfrastructure.configurate.MessageContainer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class LinkRepliesTest {

    private final MessageContainer messages = TestFiles.shippedMessages();
    private final LinkReplies replies = new LinkReplies(this.messages);

    @Test
    void anIssuedLinkOpensTheUrlWhenClicked() {
        Component reply = this.replies.reply(new LinkResult.Issued("https://forum/craftlink/link/abc/"));

        ClickEvent<?> click = reply.clickEvent();
        Assertions.assertNotNull(click);
        Assertions.assertEquals(ClickEvent.Action.OPEN_URL, click.action());
        Assertions.assertEquals("https://forum/craftlink/link/abc/", ((ClickEvent.Payload.Text) click.payload()).value());
    }

    @Test
    void anAlreadyLinkedReplyNamesTheForumUser() {
        Assertions.assertEquals(this.messages.messageFor(MessageKeys.LINK_ALREADY_LINKED,
                        MessageContainer.value("forum_user", "Steve")),
                this.replies.reply(new LinkResult.AlreadyLinked("Steve")));
    }

    @Test
    void unavailableAndUnreachableHaveTheirOwnMessages() {
        Assertions.assertEquals(this.messages.messageFor(MessageKeys.LINK_UNAVAILABLE),
                this.replies.reply(new LinkResult.Unavailable()));
        Assertions.assertEquals(this.messages.messageFor(MessageKeys.LINK_FORUM_UNREACHABLE),
                this.replies.reply(new LinkResult.Unreachable()));
    }
}
