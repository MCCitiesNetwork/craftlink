package com.minecraftcitiesnetwork.craftlink.paper.command;

import com.minecraftcitiesnetwork.craftlink.paper.message.MessageKeys;
import com.minecraftcitiesnetwork.craftlink.poll.ConnectionStatus;
import com.minecraftcitiesnetwork.pluginInfrastructure.configurate.MessageContainer;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.NotNull;

/** The lines /craftlink status shows. */
public final class StatusReplies {

    private final MessageContainer messages;
    private final DateTimeFormatter timeFormat;

    public StatusReplies(@NotNull MessageContainer messages, @NotNull ZoneId zone) {
        this.messages = messages;
        this.timeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(zone);
    }

    /** @param sharedKey whether the forum last said another server reports with this API key */
    public @NotNull List<Component> lines(@NotNull ConnectionStatus status, boolean sharedKey, @NotNull String forumUrl) {
        List<Component> lines = new ArrayList<>();
        lines.add(switch (status.state()) {
            case CONNECTED -> this.messages.messageFor(MessageKeys.STATUS_CONNECTED,
                    MessageContainer.value("url", forumUrl),
                    MessageContainer.value("server", Objects.requireNonNullElse(status.serverName(), "")));
            case NOT_CONNECTED -> this.messages.messageFor(MessageKeys.STATUS_NOT_CONNECTED,
                    MessageContainer.value("url", forumUrl));
            case KEY_REJECTED -> this.messages.messageFor(MessageKeys.STATUS_KEY_REJECTED);
            case VERSION_MISMATCH -> this.messages.messageFor(MessageKeys.STATUS_VERSION_MISMATCH);
        });
        lines.add(status.lastSuccess() == null
                ? this.messages.messageFor(MessageKeys.STATUS_NEVER_POLLED)
                : this.messages.messageFor(MessageKeys.STATUS_LAST_POLL,
                        MessageContainer.value("time", this.timeFormat.format(status.lastSuccess()))));
        if (status.backingOff()) {
            lines.add(this.messages.messageFor(MessageKeys.STATUS_BACKING_OFF,
                    MessageContainer.value("seconds", String.valueOf(status.nextDelaySeconds()))));
        }
        // Only while the forum answers: what a cycle found before an outage may no longer be so.
        boolean answering = status.state() == ConnectionStatus.State.CONNECTED && !status.backingOff();
        if (answering && status.heldUpBy() != null) {
            lines.add(this.messages.messageFor(MessageKeys.STATUS_HELD_UP, MessageContainer.value("reason", status.heldUpBy())));
        }
        if (answering && sharedKey) {
            lines.add(this.messages.messageFor(MessageKeys.STATUS_SHARED_KEY));
        }
        return lines;
    }
}
