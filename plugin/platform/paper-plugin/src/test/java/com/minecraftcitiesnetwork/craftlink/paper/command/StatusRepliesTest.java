package com.minecraftcitiesnetwork.craftlink.paper.command;

import com.minecraftcitiesnetwork.craftlink.paper.TestFiles;
import com.minecraftcitiesnetwork.craftlink.paper.action.ForumActions;
import com.minecraftcitiesnetwork.craftlink.paper.message.MessageKeys;
import com.minecraftcitiesnetwork.craftlink.poll.ConnectionStatus;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentSyncStatus;
import com.minecraftcitiesnetwork.craftlink.vote.VoteStatus;
import com.minecraftcitiesnetwork.pluginInfrastructure.configurate.MessageContainer;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class StatusRepliesTest {

    private static final PunishmentSyncStatus NO_SOURCE = punishments(PunishmentSyncStatus.State.NO_SOURCE);

    private static final ForumActions UNAVAILABLE = new ForumActions(false, Set.of());

    private final MessageContainer messages = TestFiles.shippedMessages();
    private final StatusReplies replies = new StatusReplies(this.messages, ZoneOffset.UTC);

    @Test
    void aConnectedServerShowsItsNameAndLastPoll() {
        ConnectionStatus status = new ConnectionStatus(ConnectionStatus.State.CONNECTED, "Survival",
                Instant.parse("2026-12-01T12:00:00Z"), 10, false, null);

        Assertions.assertEquals(List.of(
                this.messages.messageFor(MessageKeys.STATUS_CONNECTED, MessageContainer.value("url", "https://f"),
                        MessageContainer.value("server", "Survival")),
                this.messages.messageFor(MessageKeys.STATUS_LAST_POLL,
                        MessageContainer.value("time", "2026-12-01 12:00:00")),
                this.messages.messageFor(MessageKeys.STATUS_ACTIONS_UNAVAILABLE)),
                this.replies.lines(status, false, NO_SOURCE, UNAVAILABLE, null, "https://f"));
    }

    @Test
    void aServerThatNeverPolledSaysSo() {
        ConnectionStatus status = new ConnectionStatus(ConnectionStatus.State.NOT_CONNECTED, null, null, 10, false, null);

        Assertions.assertEquals(List.of(
                this.messages.messageFor(MessageKeys.STATUS_NOT_CONNECTED, MessageContainer.value("url", "https://f")),
                this.messages.messageFor(MessageKeys.STATUS_NEVER_POLLED)),
                this.replies.lines(status, false, NO_SOURCE, UNAVAILABLE, null, "https://f"));
    }

    @Test
    void backingOffAddsTheWaitTime() {
        ConnectionStatus status = new ConnectionStatus(ConnectionStatus.State.CONNECTED, "Survival", null, 40, true, null);

        Assertions.assertEquals(this.messages.messageFor(MessageKeys.STATUS_BACKING_OFF,
                        MessageContainer.value("seconds", "40")),
                this.replies.lines(status, false, NO_SOURCE, UNAVAILABLE, null, "https://f").get(2));
    }

    @Test
    void anOutageHoldingSyncUpAddsWhatItIs() {
        ConnectionStatus status = new ConnectionStatus(ConnectionStatus.State.CONNECTED, "Survival", null, 10, false,
                "LuckPerms took over 10 seconds to load <red>x");

        Assertions.assertEquals(this.messages.messageFor(MessageKeys.STATUS_HELD_UP,
                        MessageContainer.value("reason", "LuckPerms took over 10 seconds to load <red>x")),
                this.replies.lines(status, false, NO_SOURCE, UNAVAILABLE, null, "https://f").get(2));
    }

    @Test
    void aRejectedKeyAndAVersionMismatchHaveTheirOwnFirstLine() {
        Assertions.assertEquals(this.messages.messageFor(MessageKeys.STATUS_KEY_REJECTED), this.replies.lines(
                new ConnectionStatus(ConnectionStatus.State.KEY_REJECTED, null, null, 10, false, null), false, NO_SOURCE, UNAVAILABLE, null, "https://f").get(0));
        Assertions.assertEquals(this.messages.messageFor(MessageKeys.STATUS_VERSION_MISMATCH), this.replies.lines(
                new ConnectionStatus(ConnectionStatus.State.VERSION_MISMATCH, null, null, 10, false, null), false, NO_SOURCE, UNAVAILABLE, null, "https://f").get(0));
    }

    @Test
    void aSharedKeyIsShownWhileConnected() {
        ConnectionStatus status = new ConnectionStatus(ConnectionStatus.State.CONNECTED, "Survival", null, 10, false, null);

        Assertions.assertEquals(this.messages.messageFor(MessageKeys.STATUS_SHARED_KEY),
                this.replies.lines(status, true, NO_SOURCE, UNAVAILABLE, null, "https://f").get(2));
    }

    @Test
    void whatTheLastCyclesFoundIsNotShownWhileTheForumCantBeReached() {
        // Nothing is known about it until the forum answers again.
        ConnectionStatus held = new ConnectionStatus(ConnectionStatus.State.CONNECTED, "Survival", null, 40, true,
                "storage timed out");
        ConnectionStatus clear = new ConnectionStatus(ConnectionStatus.State.CONNECTED, "Survival", null, 40, true, null);

        Assertions.assertEquals(this.replies.lines(clear, false, NO_SOURCE, UNAVAILABLE, null, "https://f"), this.replies.lines(held, true, NO_SOURCE, UNAVAILABLE, null, "https://f"));
    }

    @Test
    void theServerSyncingPunishmentsShowsWhenItLastDid() {
        PunishmentSyncStatus syncing = new PunishmentSyncStatus(PunishmentSyncStatus.State.SYNCING,
                Instant.parse("2026-12-01T12:00:00Z"), false);

        Assertions.assertEquals(List.of(this.messages.messageFor(MessageKeys.STATUS_PUNISHMENTS_SYNCING,
                MessageContainer.value("time", "2026-12-01 12:00:00"))), punishmentLines(syncing));
    }

    @ParameterizedTest
    @CsvSource({
            "OTHER_SERVER, status.punishments-other-server",
            "UNSUPPORTED, status.punishments-unsupported",
            "FORUM_ERROR, status.punishments-forum-error",
            "STOPPED, status.punishments-stopped",
            "WAITING, status.punishments-waiting",
    })
    void eachOtherStateHasItsOwnLine(PunishmentSyncStatus.State state, String key) {
        Assertions.assertEquals(List.of(this.messages.messageFor(key)), punishmentLines(punishments(state)));
    }

    @Test
    void heldRemovalsAddALine() {
        PunishmentSyncStatus held = new PunishmentSyncStatus(PunishmentSyncStatus.State.SYNCING,
                Instant.parse("2026-12-01T12:00:00Z"), true);

        List<Component> lines = punishmentLines(held);

        Assertions.assertEquals(2, lines.size());
        Assertions.assertEquals(this.messages.messageFor(MessageKeys.STATUS_PUNISHMENTS_REMOVALS_HELD), lines.getLast());
    }

    @Test
    void withoutAPunishmentModuleThereIsNoLine() {
        Assertions.assertEquals(List.of(), punishmentLines(NO_SOURCE));
    }

    @Test
    void punishmentsAreNotShownWhileTheForumCantBeReached() {
        ConnectionStatus down = new ConnectionStatus(ConnectionStatus.State.CONNECTED, "Survival", null, 40, true, null);
        PunishmentSyncStatus held = new PunishmentSyncStatus(PunishmentSyncStatus.State.SYNCING, Instant.EPOCH, true);

        Assertions.assertEquals(this.replies.lines(down, false, NO_SOURCE, UNAVAILABLE, null, "https://f"),
                this.replies.lines(down, false, held, UNAVAILABLE, null, "https://f"));
    }

    /** The lines this adds for a connected server, after its name and last poll. */
    private @NotNull List<Component> punishmentLines(@NotNull PunishmentSyncStatus punishments) {
        ConnectionStatus connected = new ConnectionStatus(ConnectionStatus.State.CONNECTED, "Survival", null, 10, false, null);
        List<Component> lines = this.replies.lines(connected, false, punishments, UNAVAILABLE, null, "https://f");
        return lines.subList(2, lines.size() - 1);
    }

    @ParameterizedTest
    @CsvSource({
            "false, punishment, status.actions-on",
            "false, punishment deportation, status.actions-on-with-deportations",
            "false, '', status.actions-unavailable",
            "true, punishment deportation, status.actions-refused",
            "true, '', status.actions-refused",
    })
    void theLastLineSaysWhatTheForumCanDoHere(boolean refused, String available, String key) {
        ForumActions actions = new ForumActions(refused, available.isEmpty() ? Set.of() : Set.of(available.split(" ")));
        ConnectionStatus connected = new ConnectionStatus(ConnectionStatus.State.CONNECTED, "Survival", null, 10, false, null);

        Assertions.assertEquals(this.messages.messageFor(key),
                this.replies.lines(connected, false, NO_SOURCE, actions, null, "https://f").getLast());
    }

    @Test
    void refusingIsNotShownWhileTheForumCantBeReached() {
        ConnectionStatus down = new ConnectionStatus(ConnectionStatus.State.CONNECTED, "Survival", null, 40, true, null);

        Assertions.assertEquals(3, this.replies.lines(down, false, NO_SOURCE, new ForumActions(true, Set.of()), null, "https://f").size());
    }

    @Test
    void theVotesLineSaysHowManyWaitAndWhenTheLastOneCame() {
        ConnectionStatus connected = new ConnectionStatus(ConnectionStatus.State.CONNECTED, "Survival", null, 10, false, null);
        VoteStatus votes = new VoteStatus(3, Instant.parse("2026-12-25T12:00:00Z"));

        List<Component> lines = this.replies.lines(connected, false, NO_SOURCE, UNAVAILABLE, votes, "https://f");

        Assertions.assertEquals(this.replies.lines(connected, false, NO_SOURCE, UNAVAILABLE, null, "https://f").size() + 1, lines.size());
        Assertions.assertEquals(this.messages.messageFor(MessageKeys.STATUS_VOTES, MessageContainer.value("count", "3"),
                MessageContainer.value("time", "2026-12-25 12:00:00")), lines.get(2));
    }

    @Test
    void beforeTheFirstVoteTheLineSaysNoneHasCome() {
        ConnectionStatus connected = new ConnectionStatus(ConnectionStatus.State.CONNECTED, "Survival", null, 10, false, null);

        Assertions.assertEquals(this.messages.messageFor(MessageKeys.STATUS_VOTES_NONE),
                this.replies.lines(connected, false, NO_SOURCE, UNAVAILABLE, new VoteStatus(0, null), "https://f").get(2));
    }

    @Test
    void waitingVotesAreShownWhileTheForumCantBeReachedToo() {
        // Staff want to see then that they are kept.
        ConnectionStatus down = new ConnectionStatus(ConnectionStatus.State.CONNECTED, "Survival", null, 40, true, null);
        VoteStatus votes = new VoteStatus(3, Instant.parse("2026-12-25T12:00:00Z"));

        Assertions.assertEquals(this.messages.messageFor(MessageKeys.STATUS_VOTES, MessageContainer.value("count", "3"),
                MessageContainer.value("time", "2026-12-25 12:00:00")),
                this.replies.lines(down, false, NO_SOURCE, UNAVAILABLE, votes, "https://f").getLast());
    }

    private static @NotNull PunishmentSyncStatus punishments(PunishmentSyncStatus.@NotNull State state) {
        return new PunishmentSyncStatus(state, null, false);
    }
}
