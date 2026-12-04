package com.minecraftcitiesnetwork.craftlink.paper.job;

import com.google.gson.JsonObject;
import com.minecraftcitiesnetwork.craftlink.api.event.PlayerLinkedEvent;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import com.minecraftcitiesnetwork.craftlink.paper.TestFiles;
import com.minecraftcitiesnetwork.craftlink.paper.message.MessageKeys;
import com.minecraftcitiesnetwork.craftlink.poll.Handoff;
import com.minecraftcitiesnetwork.pluginInfrastructure.configurate.MessageContainer;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import org.bukkit.event.Event;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class LinkedJobHandlerTest {

    private static final UUID PLAYER = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");
    private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");
    private static final Instant DEADLINE = NOW.plusSeconds(50);

    private static final class RecordingAudience implements Audience {
        final List<Component> received = new ArrayList<>();

        @Override
        public void sendMessage(@NotNull Component message) {
            this.received.add(message);
        }
    }

    private final MessageContainer messages = TestFiles.shippedMessages();
    private final RecordingAudience audience = new RecordingAudience();
    private final List<String> console = new ArrayList<>();
    private final List<Event> events = new ArrayList<>();
    private final List<String> markedForGroups = new ArrayList<>();
    private final List<LogRecord> logged = new ArrayList<>();
    private final Logger log = quietLogger(this.logged);

    @Test
    void everyOnLinkCommandRunsWithItsPlaceholdersFilled() throws Exception {
        handler(this.audience, List.of("lp user <player> parent add linked", "say <forum_user>"))
                .handle(job(true), DEADLINE);

        Assertions.assertEquals(List.of("lp user Notch parent add linked", "say Steve"), this.console);
    }

    @Test
    void anOnlinePlayerIsToldTheirAccountIsLinked() throws Exception {
        handler(this.audience, List.of()).handle(job(true), DEADLINE);

        Assertions.assertEquals(List.of(this.messages.messageFor(MessageKeys.LINK_LINKED,
                MessageContainer.value("forum_user", "Steve"))), this.audience.received);
    }

    @Test
    void anOfflinePlayerGetsNoMessageButCommandsStillRun() throws Exception {
        handler(null, List.of("say <player>")).handle(job(true), DEADLINE);

        Assertions.assertEquals(List.of("say Notch"), this.console);
    }

    @Test
    void theLinkedEventCarriesTheForumAccount() throws Exception {
        handler(this.audience, List.of()).handle(job(true), DEADLINE);

        PlayerLinkedEvent event = Assertions.assertInstanceOf(PlayerLinkedEvent.class, this.events.get(0));
        Assertions.assertEquals(PLAYER, event.player());
        Assertions.assertEquals(3, event.forumUserId());
        Assertions.assertEquals("Steve", event.forumUsername());
    }

    @Test
    void aLinkedPlayerIsMarkedWithTheirNameSoTheirGroupsAreReported() throws Exception {
        handler(this.audience, List.of()).handle(job(true), DEADLINE);

        Assertions.assertEquals(List.of(PLAYER + " Notch"), this.markedForGroups);
    }

    @Test
    void aMainThreadThatMissesTheDeadlineFailsTheJobAndNeverRunsTheCommands() {
        // A frozen main thread: the task waits in a queue that only runs after the deadline.
        List<Runnable> queued = new ArrayList<>();
        LinkedJobHandler handler = handler(this.audience, List.of("say <player>"), queued::add, this.console::add);

        Assertions.assertThrows(TimeoutException.class, () -> handler.handle(job(true), NOW));
        queued.forEach(Runnable::run);

        Assertions.assertTrue(this.console.isEmpty(), "another server may have taken the job; it must not run twice");
        Assertions.assertTrue(this.events.isEmpty());
    }

    @Test
    void aFailingCommandIsLoggedAndTheRestOfTheLinkStillRuns() throws Exception {
        List<String> ran = new ArrayList<>();
        LinkedJobHandler handler = handler(this.audience, List.of("say one", "explode", "say three"), Runnable::run,
                command -> {
                    if (command.equals("explode")) {
                        throw new IllegalStateException("another plugin's command broke");
                    }
                    ran.add(command);
                });

        // Doesn't throw: once started, the job counts as done, so the commands that worked never run twice.
        handler.handle(job(true), DEADLINE);

        Assertions.assertEquals(List.of("say one", "say three"), ran);
        Assertions.assertEquals(1, this.events.size());
        Assertions.assertEquals(List.of(PLAYER + " Notch"), this.markedForGroups);
        Assertions.assertEquals(1, this.logged.size());
        Assertions.assertEquals(Level.WARNING, this.logged.get(0).getLevel());
    }

    @Test
    void aClassThatNoLongerLoadsIsJustAnotherFailedStep() throws Exception {
        LinkedJobHandler handler = handler(this.audience, List.of("say one"), Runnable::run, command -> {
            throw new NoClassDefFoundError("gone after a jar swap");
        });

        handler.handle(job(true), DEADLINE);

        Assertions.assertEquals(1, this.events.size(), "the rest of the link still ran");
        Assertions.assertEquals(1, this.logged.size());
    }

    @Test
    void anErrorFromAnotherPluginIsAFailedStepSoTheJobIsNotRunAgain() throws Exception {
        List<String> ran = new ArrayList<>();
        LinkedJobHandler handler = handler(this.audience, List.of("say one", "recurse", "say three"), Runnable::run,
                command -> {
                    if (command.equals("recurse")) {
                        throw new StackOverflowError();
                    }
                    ran.add(command);
                });

        handler.handle(job(true), DEADLINE);

        Assertions.assertEquals(List.of("say one", "say three"), ran);
        Assertions.assertEquals(1, this.events.size());
        Assertions.assertEquals(1, this.logged.size());
    }

    @Test
    void aJobWithoutTheForumAccountFailsAndRunsNothing() throws Exception {
        // The dispatcher turns the throw into a failed job.
        Assertions.assertThrows(ForumException.class, () -> handler(this.audience, List.of("say hi")).handle(job(false), DEADLINE));
        Assertions.assertTrue(this.console.isEmpty());
    }

    private @NotNull LinkedJobHandler handler(@Nullable Audience online, @NotNull List<String> commands) {
        return handler(online, commands, Runnable::run, this.console::add);
    }

    private @NotNull LinkedJobHandler handler(@Nullable Audience online, @NotNull List<String> commands,
                                              @NotNull Executor mainThread, @NotNull Consumer<String> console) {
        return new LinkedJobHandler(() -> commands, this.messages, id -> online, console, this.events::add,
                (player, name) -> this.markedForGroups.add(player + " " + name),
                new Handoff(mainThread, Clock.fixed(NOW, ZoneOffset.UTC)), this.log);
    }

    private static @NotNull Logger quietLogger(@NotNull List<LogRecord> records) {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                records.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        return logger;
    }

    private static @NotNull Job job(boolean withForumUser) {
        JsonObject payload = new JsonObject();
        if (withForumUser) {
            payload.addProperty("forum_user_id", 3);
            payload.addProperty("forum_username", "Steve");
        }
        return new Job(12, "linked", PLAYER, "Notch", payload);
    }
}
