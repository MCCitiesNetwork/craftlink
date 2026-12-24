package com.minecraftcitiesnetwork.craftlink.paper.command;

import com.minecraftcitiesnetwork.craftlink.paper.action.ForumActions;
import com.minecraftcitiesnetwork.craftlink.paper.message.MessageKeys;
import com.minecraftcitiesnetwork.craftlink.poll.ConnectionStatus;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentSyncStatus;
import com.minecraftcitiesnetwork.craftlink.vote.VoteStatus;
import com.minecraftcitiesnetwork.pluginInfrastructure.configurate.MessageContainer;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** The lines /craftlink status shows. */
public final class StatusReplies {

    private final MessageContainer messages;
    private final DateTimeFormatter timeFormat;

    public StatusReplies(@NotNull MessageContainer messages, @NotNull ZoneId zone) {
        this.messages = messages;
        this.timeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(zone);
    }

    /**
     * @param sharedKey whether the forum last said another server reports with this API key
     * @param votes null when no module receives votes
     */
    public @NotNull List<Component> lines(@NotNull ConnectionStatus status, boolean sharedKey,
                                          @NotNull PunishmentSyncStatus punishments, @NotNull ForumActions actions,
                                          @Nullable VoteStatus votes, @NotNull String forumUrl) {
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
        if (answering) {
            addPunishments(lines, punishments);
        }
        // Not only then: while the forum is down, staff want to see that votes are kept.
        if (votes != null) {
            lines.add(votes.lastReceived() == null ? this.messages.messageFor(MessageKeys.STATUS_VOTES_NONE)
                    : this.messages.messageFor(MessageKeys.STATUS_VOTES, MessageContainer.value("count", String.valueOf(votes.waiting())),
                            MessageContainer.value("time", this.timeFormat.format(votes.lastReceived()))));
        }
        if (answering) {
            lines.add(this.messages.messageFor(actionsKey(actions)));
        }
        return lines;
    }

    private static @NotNull String actionsKey(@NotNull ForumActions actions) {
        if (actions.refused()) {
            return MessageKeys.STATUS_ACTIONS_REFUSED;
        }
        if (actions.available().isEmpty()) {
            return MessageKeys.STATUS_ACTIONS_UNAVAILABLE;
        }
        return actions.available().contains("deportation") ? MessageKeys.STATUS_ACTIONS_ON_WITH_DEPORTATIONS
                : MessageKeys.STATUS_ACTIONS_ON;
    }

    private void addPunishments(@NotNull List<Component> lines, @NotNull PunishmentSyncStatus punishments) {
        switch (punishments.state()) {
            case NO_SOURCE -> { }
            case SYNCING -> lines.add(this.messages.messageFor(MessageKeys.STATUS_PUNISHMENTS_SYNCING,
                    MessageContainer.value("time", this.timeFormat.format(punishments.lastSync()))));
            case OTHER_SERVER -> lines.add(this.messages.messageFor(MessageKeys.STATUS_PUNISHMENTS_OTHER_SERVER));
            case UNSUPPORTED -> lines.add(this.messages.messageFor(MessageKeys.STATUS_PUNISHMENTS_UNSUPPORTED));
            case FORUM_ERROR -> lines.add(this.messages.messageFor(MessageKeys.STATUS_PUNISHMENTS_FORUM_ERROR));
            case STOPPED -> lines.add(this.messages.messageFor(MessageKeys.STATUS_PUNISHMENTS_STOPPED));
            case WAITING -> lines.add(this.messages.messageFor(MessageKeys.STATUS_PUNISHMENTS_WAITING));
        }
        if (punishments.removalsHeld()) {
            lines.add(this.messages.messageFor(MessageKeys.STATUS_PUNISHMENTS_REMOVALS_HELD));
        }
    }
}
