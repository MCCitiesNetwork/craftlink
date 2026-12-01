package com.minecraftcitiesnetwork.craftlink.paper.job;

import com.minecraftcitiesnetwork.craftlink.api.event.PlayerLinkedEvent;
import com.minecraftcitiesnetwork.craftlink.forum.ForumJson;
import com.minecraftcitiesnetwork.craftlink.forum.ForumUser;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import com.minecraftcitiesnetwork.craftlink.job.JobHandler;
import com.minecraftcitiesnetwork.craftlink.paper.config.CraftLinkSettings;
import com.minecraftcitiesnetwork.craftlink.paper.message.MessageKeys;
import com.minecraftcitiesnetwork.pluginInfrastructure.configurate.MessageContainer;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import net.kyori.adventure.audience.Audience;
import org.bukkit.event.Event;
import org.jetbrains.annotations.NotNull;

/**
 * A player linked their account through this server: runs the on-link commands, tells the
 * player if they are still online here, fires {@link PlayerLinkedEvent}, and marks them so their
 * groups are reported. All on the main thread.
 */
public final class LinkedJobHandler implements JobHandler {

    private final AtomicReference<CraftLinkSettings> settings;
    private final MessageContainer messages;
    private final Function<UUID, Audience> onlinePlayers;
    private final Consumer<String> console;
    private final Consumer<Event> events;
    private final BiConsumer<UUID, String> afterLink;
    private final Executor mainThread;

    /**
     * @param onlinePlayers returns the online player, or null when they are not on this server
     * @param console runs one console command
     * @param events fires a Bukkit event
     * @param afterLink marks the player, with their name, so their groups are reported
     */
    public LinkedJobHandler(@NotNull AtomicReference<CraftLinkSettings> settings, @NotNull MessageContainer messages,
                            @NotNull Function<UUID, Audience> onlinePlayers, @NotNull Consumer<String> console,
                            @NotNull Consumer<Event> events, @NotNull BiConsumer<UUID, String> afterLink,
                            @NotNull Executor mainThread) {
        this.settings = settings;
        this.messages = messages;
        this.onlinePlayers = onlinePlayers;
        this.console = console;
        this.events = events;
        this.afterLink = afterLink;
        this.mainThread = mainThread;
    }

    /** Throws before running anything when the payload lacks the forum account; the dispatcher fails the job. */
    @Override
    public @NotNull CompletableFuture<Void> handle(@NotNull Job job) {
        ForumUser forumUser = ForumJson.forumUser(job.payload());
        return CompletableFuture.runAsync(() -> {
            for (String command : this.settings.get().onLink().commands()) {
                this.console.accept(CommandPlaceholders.fill(command, job.playerName(), job.player(), forumUser.username()));
            }
            Audience player = this.onlinePlayers.apply(job.player());
            if (player != null) {
                player.sendMessage(this.messages.messageFor(MessageKeys.LINK_LINKED,
                        MessageContainer.value("forum_user", forumUser.username())));
            }
            this.events.accept(new PlayerLinkedEvent(job.player(), job.playerName(), forumUser.id(), forumUser.username()));
            this.afterLink.accept(job.player(), job.playerName());
        }, this.mainThread);
    }
}
