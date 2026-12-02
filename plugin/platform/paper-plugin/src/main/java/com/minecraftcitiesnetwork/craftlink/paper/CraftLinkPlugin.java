package com.minecraftcitiesnetwork.craftlink.paper;

import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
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
import org.bukkit.plugin.IllegalPluginAccessException;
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
    private @Nullable Poller poller;
    private @Nullable Handoff toMainThread;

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
        Executor mainThread = mainThreadExecutor();
        ForumApi forum = new HttpForumApi(background.http(), () -> this.settings.get().connection());
        Clock clock = Clock.systemUTC();
        Handoff toMainThread = new Handoff(mainThread, clock);
        this.toMainThread = toMainThread;

        // LuckPerms is a required dependency, so it is loaded before this plugin enables.
        LuckPerms luckPerms = LuckPermsProvider.get();
        GroupReporter groups = new GroupReporter(forum, new LuckPermsGroupSource(luckPerms), getLogger());
        Consumer<Event> events = event -> getServer().getPluginManager().callEvent(event);
        JobDispatcher dispatcher = new JobDispatcher(forum, Map.of(
                "linked", new LinkedJobHandler(() -> this.settings.get().onLink().commands(), this.messages, id -> getServer().getPlayer(id),
                        command -> getServer().dispatchCommand(getServer().getConsoleSender(), command), events,
                        groups::mark, toMainThread, getLogger()),
                "unlinked", new UnlinkedJobHandler(events, toMainThread),
                "resync", (job, deadline) -> groups.resync(job.player())));
        StatusReporter status = new StatusReporter(forum, () -> statusSnapshot(toMainThread, clock), clock);
        Poller poller = new Poller(forum, dispatcher, List.of(groups::flush, status::report),
                new Backoff(() -> this.settings.get().pollIntervalSeconds()), clock, getLogger());
        this.poller = poller;

        GroupChangeListener groupChanges = new GroupChangeListener(groups::mark);
        getServer().getPluginManager().registerEvents(groupChanges, this);
        groupChanges.subscribe(luckPerms, this);

        PollLoop loop = new PollLoop(pollThread, poller, getLogger());
        LinkService links = new LinkService(forum, poller::state, background.requests());
        LinkReplies linkReplies = new LinkReplies(this.messages);
        StatusReplies statusReplies = new StatusReplies(this.messages, ZoneId.systemDefault());
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
            event.registrar().register(LinkCommand.create(links, linkReplies, this.messages, mainThread),
                    LinkCommand.DESCRIPTION);
            event.registrar().register(CraftLinkCommand.create(poller, statusReplies,
                    () -> this.settings.get().forumUrl(), () -> reload(poller, loop, background.requests(), pollThread, mainThread), this.messages,
                    mainThread), CraftLinkCommand.DESCRIPTION);
        });

        // The first cycle runs the handshake.
        pollThread.execute(loop::run);
    }

    @Override
    public void onDisable() {
        Poller running = this.poller;
        if (running != null) {
            // Between jobs, not mid-job: a job whose work ran still reports back before the threads stop.
            running.stop();
        }
        Handoff handoffs = this.toMainThread;
        if (handoffs != null) {
            // This plugin can't run main-thread work any more, so nothing should wait for it.
            handoffs.stop();
        }
        Background threads = this.background;
        if (threads != null) {
            threads.stop(getLogger());
        }
    }

    /**
     * Paper's main-thread executor, keeping to the {@link Executor} contract: once this plugin is
     * disabled, Paper refuses tasks with its own exception, which becomes the standard
     * {@link RejectedExecutionException} the rest of CraftLink understands as "stopping".
     */
    private @NotNull Executor mainThreadExecutor() {
        Executor paper = getServer().getScheduler().getMainThreadExecutor(this);
        return task -> {
            try {
                paper.execute(task);
            } catch (IllegalPluginAccessException disabled) {
                throw new RejectedExecutionException(disabled);
            }
        };
    }

    /** The player counts, read on the main thread; empty when it is too busy to answer in time. */
    private @NotNull Optional<ServerStatus> statusSnapshot(@NotNull Handoff mainThread, @NotNull Clock clock) {
        try {
            return Optional.of(mainThread.call(
                    () -> new ServerStatus(getServer().getOnlinePlayers().size(), getServer().getMaxPlayers()),
                    clock.instant().plus(STATUS_SNAPSHOT_LIMIT)));
        } catch (TimeoutException busy) {
            return Optional.empty();
        }
    }

    /**
     * The threads and connections CraftLink runs on: the poll thread for cycles and the settings half
     * of reloads; a small pool for /link requests and reload's file reads, so neither waits behind a
     * cycle; and the HTTP client.
     */
    private record Background(@NotNull ScheduledExecutorService poll, @NotNull ExecutorService requests,
                              @NotNull HttpClient http) {

        /**
         * How long a stop waits for the cycle in progress to finish the job in hand and report it:
         * one request's limit. Main-thread handoffs are already called off, so only an HTTP request
         * or a LuckPerms load waits, each bounded by about this long.
         */
        private static final long GRACE_SECONDS = ForumApi.REQUEST_TIMEOUT.toSeconds();

        static @NotNull Background start(@NotNull ClassLoader pluginClassLoader) {
            ScheduledThreadPoolExecutor poll = new ScheduledThreadPoolExecutor(1, threads("CraftLink", pluginClassLoader));
            // A stop drops a cycle that is still waiting for its time, rather than running it.
            poll.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
            return new Background(
                    poll,
                    Executors.newFixedThreadPool(2, threads("CraftLink /link", pluginClassLoader)),
                    // The client's own default executor: the poll thread waits on each reply, so it can't also
                    // process them. Requests are bounded as a whole in HttpForumApi.
                    HttpClient.newBuilder()
                            .version(HttpClient.Version.HTTP_1_1)
                            .build());
        }

        /**
         * Stops everything. The cycle in progress gets one request's time ({@link #GRACE_SECONDS}) to
         * finish the job it is on and report it; after that it is interrupted, which ends a request or wait as "stopping", not as
         * a forum failure.
         */
        void stop(@NotNull Logger logger) {
            this.poll.shutdown();
            this.requests.shutdown();
            try {
                this.poll.awaitTermination(GRACE_SECONDS, TimeUnit.SECONDS);
                this.poll.shutdownNow();
                this.requests.shutdownNow();
                this.http.shutdownNow();
                if (!this.poll.awaitTermination(GRACE_SECONDS, TimeUnit.SECONDS)
                        || !this.requests.awaitTermination(GRACE_SECONDS, TimeUnit.SECONDS)) {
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
     * Runs a cycle, then schedules the next after the delay the poller asks for. Cycles never overlap:
     * everything here runs on the one CraftLink thread. The loop ends only when CraftLink is stopping:
     * anything else a cycle throws, even an error such as a class that no longer loads after the jar
     * was replaced, is logged and backs off.
     */
    private static final class PollLoop {

        private final ScheduledExecutorService pool;
        private final Poller poller;
        private final Logger logger;
        private @Nullable ScheduledFuture<?> next;

        PollLoop(@NotNull ScheduledExecutorService pool, @NotNull Poller poller, @NotNull Logger logger) {
            this.pool = pool;
            this.poller = poller;
            this.logger = logger;
        }

        void run() {
            long delay;
            try {
                delay = this.poller.pollOnce();
            } catch (Throwable ex) {
                if (this.poller.stopping()) {
                    return;
                }
                this.logger.log(Level.SEVERE, "A CraftLink sync cycle failed unexpectedly; trying again later.", ex);
                delay = this.poller.recordUnexpectedFailure();
            }
            if (this.poller.stopping()) {
                return;
            }
            try {
                this.next = this.pool.schedule(this::run, delay, TimeUnit.SECONDS);
            } catch (RejectedExecutionException stopping) {
                // The plugin is shutting down; there is nothing to schedule.
                this.logger.fine("Not scheduling another poll: CraftLink is stopping.");
            }
        }

        /**
         * Brings the scheduled cycle forward to run as soon as this task ends. CraftLink thread only,
         * so no cycle is running meanwhile. With nothing scheduled yet, the first cycle is still
         * queued, and it starts with a handshake anyway.
         */
        void runSoon() {
            ScheduledFuture<?> scheduled = this.next;
            if (scheduled != null && scheduled.cancel(false)) {
                try {
                    this.next = this.pool.schedule(this::run, 0, TimeUnit.SECONDS);
                } catch (RejectedExecutionException stopping) {
                    // Stopping: there is no next cycle to bring forward.
                }
            }
        }
    }

    /**
     * Reads both files on a background thread; a broken file keeps the previous settings in force.
     * The messages are swapped in on the main thread. The settings are swapped in on the poll thread,
     * between cycles, and the loop reconnects with them at once: a cycle never sees settings change
     * half-way (claiming from one forum and reporting to another), and a reply to the old key can't
     * undo the new one.
     */
    private @NotNull CompletableFuture<Boolean> reload(@NotNull Poller poller, @NotNull PollLoop loop, @NotNull Executor files,
                                                       @NotNull Executor pollThread, @NotNull Executor mainThread) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return new Loaded(loadSettings(), loadMessages());
            } catch (IOException ex) {
                getLogger().log(Level.WARNING, "Reload failed; keeping the previous settings.", ex);
                return null;
            }
        }, files).thenApplyAsync(loaded -> {
            if (loaded != null) {
                this.messages.load(loaded.messages());
            }
            return loaded;
        }, mainThread).thenApplyAsync(loaded -> {
            if (loaded == null) {
                return false;
            }
            this.settings.set(loaded.settings());
            // The loop reconnects at once, through a normal cycle, so its success resets any backoff.
            poller.reconnect();
            loop.runSoon();
            return true;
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
