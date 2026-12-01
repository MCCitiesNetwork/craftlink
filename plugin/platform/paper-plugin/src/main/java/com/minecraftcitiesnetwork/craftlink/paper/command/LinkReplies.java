package com.minecraftcitiesnetwork.craftlink.paper.command;

import com.minecraftcitiesnetwork.craftlink.link.LinkResult;
import com.minecraftcitiesnetwork.craftlink.paper.message.MessageKeys;
import com.minecraftcitiesnetwork.pluginInfrastructure.configurate.MessageContainer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.jetbrains.annotations.NotNull;

/** The reply a player gets for each outcome of /link. */
public final class LinkReplies {

    private final MessageContainer messages;

    public LinkReplies(@NotNull MessageContainer messages) {
        this.messages = messages;
    }

    public @NotNull Component reply(@NotNull LinkResult result) {
        return switch (result) {
            // The click is attached here, not in messages.yml: no placeholder may fill a click target.
            case LinkResult.Issued issued -> this.messages.messageFor(MessageKeys.LINK_OPEN,
                    MessageContainer.value("url", issued.url())).clickEvent(ClickEvent.openUrl(issued.url()));
            case LinkResult.AlreadyLinked linked -> this.messages.messageFor(MessageKeys.LINK_ALREADY_LINKED,
                    MessageContainer.value("forum_user", linked.forumUsername()));
            case LinkResult.Unavailable ignored -> this.messages.messageFor(MessageKeys.LINK_UNAVAILABLE);
            case LinkResult.Unreachable ignored -> this.messages.messageFor(MessageKeys.LINK_FORUM_UNREACHABLE);
        };
    }
}
