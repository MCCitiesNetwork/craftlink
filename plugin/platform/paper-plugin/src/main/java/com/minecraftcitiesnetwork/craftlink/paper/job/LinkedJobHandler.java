package com.minecraftcitiesnetwork.craftlink.paper.job;

import com.minecraftcitiesnetwork.craftlink.api.event.PlayerLinkedEvent;
import com.minecraftcitiesnetwork.craftlink.forum.ForumJson;
import com.minecraftcitiesnetwork.craftlink.forum.ForumUser;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import com.minecraftcitiesnetwork.craftlink.job.JobHandler;
import com.minecraftcitiesnetwork.craftlink.poll.Handoff;
import com.minecraftcitiesnetwork.craftlink.paper.config.CraftLinkSettings;
import com.minecraftcitiesnetwork.craftlink.paper.message.MessageKeys;
import com.minecraftcitiesnetwork.pluginInfrastructure.configurate.MessageContainer;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;
import net.kyori.adventure.audience.Audience;
import org.bukkit.event.Event;
import org.jetbrains.annotations.NotNull;

/**
 * A player linked their account through this server: runs the on-link commands, tells the player if
 * they are still online here, fires {@link PlayerLinkedEvent}, and marks them so their groups are
 * reported. All on the main thread, and only if that thread starts it before the job's deadline:
 * otherwise nothing runs and the job fails, so another server can take it.
 *
 * <p>Once the work has started it counts as done, so the job is never retried after any of it ran.
 * A step that fails, such as a command another plugin throws in, is logged and the rest still run:
 * a retry would run the commands that worked a second time.
 */
public final class LinkedJobHandler implements JobHandler {

    private final AtomicReference<CraftLinkSettings> settings;
    private final MessageContainer messages;
    private final Function<UUID, Audience> onlinePlayers;
    private final Consumer<String> console;
    private final Consumer<Event> events;
    private final BiConsumer<UUID, String> afterLink;
    private final Executor mainThread;
    private final Clock clock;
    private final Logger logger;

    /**
     * @param onlinePlayers returns the online player, or null when they are not on this server
     * @param console runs one console command
     * @param events fires a Bukkit event
     * @param afterLink marks the player, with their name, so their groups are reported
     */
    public LinkedJobHandler(@NotNull AtomicReference<CraftLinkSettings> settings, @NotNull MessageContainer messages,
                            @NotNull Function<UUID, Audience> onlinePlayers, @NotNull Consumer<String> console,
                            @NotNull Consumer<Event> events, @NotNull BiConsumer<UUID, String> afterLink,
                            @NotNull Executor mainThread, @NotNull Clock clock, @NotNull Logger logger) {
        this.settings = settings;
        this.messages = messages;
        this.onlinePlayers = onlinePlayers;
        this.console = console;
        this.events = events;
        this.afterLink = afterLink;
        this.mainThread = mainThread;
        this.clock = clock;
        this.logger = logger;
    }

    /** Throws before running anything when the payload lacks the forum account; the dispatcher fails the job. */
    @Override
    public void handle(@NotNull Job job, @NotNull Instant deadline) throws TimeoutException {
        ForumUser forumUser = ForumJson.forumUser(job.payload());
        Handoff.run(this.mainThread, () -> {
            for (String command : this.settings.get().onLink().commands()) {
                String filled = CommandPlaceholders.fill(command, job.playerName(), job.player(), forumUser.username());
                step("on-link command '" + filled + "'", job, () -> this.console.accept(filled));
            }
            step("the linked message", job, () -> {
                Audience player = this.onlinePlayers.apply(job.player());
                if (player != null) {
                    player.sendMessage(this.messages.messageFor(MessageKeys.LINK_LINKED,
                            MessageContainer.value("forum_user", forumUser.username())));
                }
            });
            step("PlayerLinkedEvent", job, () -> this.events.accept(
                    new PlayerLinkedEvent(job.player(), job.playerName(), forumUser.id(), forumUser.username())));
            step("the group report", job, () -> this.afterLink.accept(job.player(), job.playerName()));
        }, deadline, this.clock);
    }

    private void step(@NotNull String what, @NotNull Job job, @NotNull Runnable work) {
        try {
            work.run();
        } catch (RuntimeException ex) {
            this.logger.log(Level.WARNING, "Linking " + job.playerName() + ": " + what + " failed. "
                    + "The rest of the link still ran, and the job isn't retried.", ex);
        }
    }
}
