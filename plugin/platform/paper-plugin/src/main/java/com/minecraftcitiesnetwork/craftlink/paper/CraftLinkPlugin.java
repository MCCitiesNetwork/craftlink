package com.minecraftcitiesnetwork.craftlink.paper;

import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.HttpForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.ServerStatus;
import com.minecraftcitiesnetwork.craftlink.groups.GroupReporter;
import com.minecraftcitiesnetwork.craftlink.job.JobDispatcher;
import com.minecraftcitiesnetwork.craftlink.link.LinkService;
import com.minecraftcitiesnetwork.craftlink.paper.command.CraftLinkCommand;
import com.minecraftcitiesnetwork.craftlink.paper.command.LinkCommand;
import com.minecraftcitiesnetwork.craftlink.paper.command.LinkReplies;
import com.minecraftcitiesnetwork.craftlink.paper.command.StatusReplies;
import com.minecraftcitiesnetwork.craftlink.paper.config.CraftLinkSettings;
import com.minecraftcitiesnetwork.craftlink.paper.config.PluginFiles;
import com.minecraftcitiesnetwork.craftlink.paper.groups.GroupChangeListener;
import com.minecraftcitiesnetwork.craftlink.paper.groups.LuckPermsGroupSource;
import com.minecraftcitiesnetwork.craftlink.paper.job.LinkedJobHandler;
import com.minecraftcitiesnetwork.craftlink.paper.job.UnlinkedJobHandler;
import com.minecraftcitiesnetwork.craftlink.poll.Backoff;
import com.minecraftcitiesnetwork.craftlink.poll.Handoff;
import com.minecraftcitiesnetwork.craftlink.poll.Poller;
import com.minecraftcitiesnetwork.craftlink.status.StatusReporter;
import com.minecraftcitiesnetwork.pluginInfrastructure.configurate.MessageContainer;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import org.bukkit.event.Event;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.configurate.ConfigurationNode;

/**
 * Wires CraftLink together. It runs only on a server, so it is verified by hand with runServer;
 * every rule it calls is unit tested in core and in this module.
 */
public final class CraftLinkPlugin extends JavaPlugin {

    /** How long a status report waits for the main thread before skipping this cycle. */
    private static final Duration STATUS_SNAPSHOT_LIMIT = Duration.ofSeconds(5);

    private final AtomicReference<CraftLinkSettings> settings = new AtomicReference<>();
    private final MessageContainer messages = new MessageContainer();
    // Stopped in onDisable.
    private @Nullable Background background;

    @Override
    public void onEnable() {
        try {
            this.settings.set(loadSettings());
            this.messages.load(loadMessages());
        } catch (IOException ex) {
            getLogger().log(Level.SEVERE, "Could not load config.yml or messages.yml; disabling.", ex);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        Background background = Background.start(getClass().getClassLoader());
        this.background = background;
        ScheduledExecutorService pollThread = background.poll();
        Executor mainThread = getServer().getScheduler().getMainThreadExecutor(this);
        ForumApi forum = new HttpForumApi(background.http(), () -> this.settings.get().connection());
        Clock clock = Clock.systemUTC();

        // LuckPerms is a required dependency, so it is loaded before this plugin enables.
        LuckPerms luckPerms = LuckPermsProvider.get();
        GroupReporter groups = new GroupReporter(forum, new LuckPermsGroupSource(luckPerms), getLogger());
        Consumer<Event> events = event -> getServer().getPluginManager().callEvent(event);
        JobDispatcher dispatcher = new JobDispatcher(forum, Map.of(
                "linked", new LinkedJobHandler(this.settings, this.messages, id -> getServer().getPlayer(id),
                        command -> getServer().dispatchCommand(getServer().getConsoleSender(), command), events,
                        groups::mark, mainThread, clock),
                "unlinked", new UnlinkedJobHandler(events, mainThread, clock),
                "resync", (job, deadline) -> groups.resync(job.player())));
        StatusReporter status = new StatusReporter(forum, () -> statusSnapshot(mainThread), clock);
        Poller poller = new Poller(forum, dispatcher, List.of(groups::flush, status::report),
                new Backoff(() -> this.settings.get().pollIntervalSeconds()), clock, getLogger());

        GroupChangeListener groupChanges = new GroupChangeListener(groups::mark);
        getServer().getPluginManager().registerEvents(groupChanges, this);
        groupChanges.subscribe(luckPerms, this);

        LinkService links = new LinkService(forum, poller::state, background.requests());
        LinkReplies linkReplies = new LinkReplies(this.messages);
        StatusReplies statusReplies = new StatusReplies(this.messages, ZoneId.systemDefault());
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
            event.registrar().register(LinkCommand.create(links, linkReplies, this.messages, mainThread),
                    LinkCommand.DESCRIPTION);
            event.registrar().register(CraftLinkCommand.create(poller, statusReplies,
                    () -> this.settings.get().forumUrl(), () -> reload(poller, pollThread, mainThread), this.messages,
                    mainThread), CraftLinkCommand.DESCRIPTION);
        });

        // The first cycle runs the handshake.
        pollThread.execute(new PollLoop(pollThread, poller, getLogger())::run);
    }

    @Override
    public void onDisable() {
        Background running = this.background;
        if (running != null) {
            running.stop(getLogger());
        }
    }

    /** The player counts, read on the main thread; empty when it is too busy to answer in time. */
    private @NotNull Optional<ServerStatus> statusSnapshot(@NotNull Executor mainThread) {
        try {
            return Optional.of(Handoff.call(mainThread,
                    () -> new ServerStatus(getServer().getOnlinePlayers().size(), getServer().getMaxPlayers()),
                    STATUS_SNAPSHOT_LIMIT));
        } catch (TimeoutException busy) {
            return Optional.empty();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new CancellationException("CraftLink is stopping");
        }
    }

    /**
     * The threads and connections CraftLink runs on: the poll thread for cycles, reloads and their
     * handshakes, a small pool for /link requests so they never wait behind a cycle, and the HTTP client.
     */
    private record Background(@NotNull ScheduledExecutorService poll, @NotNull ExecutorService requests,
                              @NotNull HttpClient http) {

        static @NotNull Background start(@NotNull ClassLoader pluginClassLoader) {
            return new Background(
                    Executors.newSingleThreadScheduledExecutor(threads("CraftLink", pluginClassLoader)),
                    Executors.newFixedThreadPool(2, threads("CraftLink /link", pluginClassLoader)),
                    // The client's own default executor: the poll thread blocks on send(), so it can't also
                    // process the replies.
                    HttpClient.newBuilder()
                            .version(HttpClient.Version.HTTP_1_1)
                            .connectTimeout(Duration.ofSeconds(10))
                            .build());
        }

        /** Stops everything. Interrupting the poll thread ends a request in progress; that is not a forum failure. */
        void stop(@NotNull Logger logger) {
            this.poll.shutdownNow();
            this.requests.shutdownNow();
            this.http.shutdownNow();
            try {
                if (!this.poll.awaitTermination(10, TimeUnit.SECONDS)
                        || !this.requests.awaitTermination(10, TimeUnit.SECONDS)) {
                    logger.severe("CraftLink's background threads did not stop in time.");
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                logger.log(Level.SEVERE, "Interrupted while stopping CraftLink's background threads.", ex);
            }
        }

        private static @NotNull ThreadFactory threads(@NotNull String name, @NotNull ClassLoader pluginClassLoader) {
            return runnable -> {
                Thread thread = new Thread(runnable, name);
                thread.setContextClassLoader(pluginClassLoader);
                thread.setDaemon(true);
                return thread;
            };
        }
    }

    /**
     * Runs a cycle, then schedules the next after the delay the poller asks for. Cycles never overlap,
     * and a cycle that fails in an unexpected way is logged and the loop carries on.
     */
    private record PollLoop(@NotNull ScheduledExecutorService pool, @NotNull Poller poller, @NotNull Logger logger) {

        void run() {
            long delay;
            try {
                delay = this.poller.pollOnce();
            } catch (CancellationException stopping) {
                return;
            } catch (RuntimeException ex) {
                this.logger.log(Level.SEVERE, "A CraftLink sync cycle failed unexpectedly; trying again later.", ex);
                delay = this.poller.status().nextDelaySeconds();
            }
            try {
                this.pool.schedule(this::run, delay, TimeUnit.SECONDS);
            } catch (RejectedExecutionException stopping) {
                // The plugin is shutting down; there is nothing to schedule.
                this.logger.fine("Not scheduling another poll: CraftLink is stopping.");
            }
        }
    }

    /**
     * Reads both files on the poll thread and swaps them in on the main thread, only when both loaded;
     * a broken file leaves the previous settings in force. Then reconnects with a handshake, queued on
     * the poll thread like a cycle, so it can't race one in flight (a reply to the old key must not
     * undo the new one).
     */
    private @NotNull CompletableFuture<Boolean> reload(@NotNull Poller poller, @NotNull Executor pollThread,
                                                       @NotNull Executor mainThread) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return new Loaded(loadSettings(), loadMessages());
            } catch (IOException ex) {
                getLogger().log(Level.WARNING, "Reload failed; keeping the previous settings.", ex);
                return null;
            }
        }, pollThread).thenApplyAsync(loaded -> {
            if (loaded == null) {
                return false;
            }
            this.settings.set(loaded.settings());
            this.messages.load(loaded.messages());
            return true;
        }, mainThread).thenApplyAsync(loaded -> {
            if (loaded) {
                try {
                    poller.handshake();
                } catch (ForumException unreachable) {
                    // /craftlink status shows it, and the next cycle tries again.
                }
            }
            return loaded;
        }, pollThread);
    }

    private record Loaded(@NotNull CraftLinkSettings settings, @NotNull ConfigurationNode messages) {
    }

    private @NotNull CraftLinkSettings loadSettings() throws IOException {
        PluginFiles.Loaded loaded = PluginFiles.load(getDataFolder().toPath(), "config.yml", bundled("config.yml"));
        if (!loaded.missingKeys().isEmpty()) {
            getLogger().warning("config.yml is missing keys added in this version: " + loaded.missingKeys()
                    + ". See defaults/config.yml.");
        }
        CraftLinkSettings result = loaded.operator().get(CraftLinkSettings.class);
        if (result == null) {
            throw new IOException("config.yml is empty");
        }
        return result;
    }

    /** The operator's messages.yml, with keys it lacks filled from the bundled one, in memory only. */
    private @NotNull ConfigurationNode loadMessages() throws IOException {
        PluginFiles.Loaded loaded = PluginFiles.load(getDataFolder().toPath(), "messages.yml", bundled("messages.yml"));
        loaded.operator().mergeFrom(loaded.bundled());
        return loaded.operator();
    }

    private byte @NotNull [] bundled(@NotNull String name) throws IOException {
        try (InputStream stream = getResource(name)) {
            if (stream == null) {
                throw new IOException("No bundled " + name + " in the jar");
            }
            return stream.readAllBytes();
        }
    }
}
