package com.minecraftcitiesnetwork.craftlink.paper;

import com.minecraftcitiesnetwork.craftlink.Stopping;
import com.minecraftcitiesnetwork.craftlink.appeal.AppealCodes;
import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.HttpForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.ServerStatus;
import com.minecraftcitiesnetwork.craftlink.groups.GroupReporter;
import com.minecraftcitiesnetwork.craftlink.job.JobDispatcher;
import com.minecraftcitiesnetwork.craftlink.link.LinkService;
import com.minecraftcitiesnetwork.craftlink.paper.action.ForumActions;
import com.minecraftcitiesnetwork.craftlink.paper.appeal.AppealScreen;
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
import com.minecraftcitiesnetwork.craftlink.paper.vote.LuckPermsPlayerLookup;
import com.minecraftcitiesnetwork.craftlink.poll.Backoff;
import com.minecraftcitiesnetwork.craftlink.poll.Handoff;
import com.minecraftcitiesnetwork.craftlink.poll.PollLoop;
import com.minecraftcitiesnetwork.craftlink.poll.Poller;
import com.minecraftcitiesnetwork.craftlink.punishment.ActionHandler;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentRegistry;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentSync;
import com.minecraftcitiesnetwork.craftlink.status.StatusReporter;
import com.minecraftcitiesnetwork.craftlink.vote.VoteReporter;
import com.minecraftcitiesnetwork.pluginInfrastructure.configurate.MessageContainer;
import com.minecraftcitiesnetwork.pluginInfrastructure.modules.ModuleLifecycleManager;
import com.minecraftcitiesnetwork.pluginInfrastructure.modules.ModuleLoader;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;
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
    // Made here, so that it exists before any module starts.
    private final PunishmentRegistry punishments = new PunishmentRegistry();
    // Stopped in onDisable.
    private @Nullable Background background;
    private @Nullable Poller poller;
    private @Nullable Handoff toMainThread;
    private @Nullable ModuleLifecycleManager<CraftLinkPlugin> modules;
    private @Nullable AppealScreen appeals;
    private @Nullable VoteReporter votes;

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
        Executor mainThread = mainThreadExecutor();
        ForumApi forum = new HttpForumApi(background.http(), () -> this.settings.get().connection());
        Clock clock = Clock.systemUTC();
        Handoff toMainThread = new Handoff(mainThread, clock);
        this.toMainThread = toMainThread;

        // LuckPerms is a required dependency, so it is loaded before this plugin enables.
        LuckPerms luckPerms = LuckPermsProvider.get();
        GroupReporter groups = new GroupReporter(forum, new LuckPermsGroupSource(luckPerms), getLogger());
        Consumer<Event> events = event -> getServer().getPluginManager().callEvent(event);
        Supplier<ForumActions> actions = ForumActions.live(this.settings::get, this.punishments::actions);
        // Read where it is used, so a reload counts for the claim, the status report and an action already claimed.
        Supplier<Set<String>> offered = () -> actions.get().offered();
        ActionHandler staffActions = new ActionHandler(this.punishments, offered, clock, getLogger());
        JobDispatcher dispatcher = new JobDispatcher(forum, Map.of(
                "linked", new LinkedJobHandler(() -> this.settings.get().onLink().commands(), this.messages, id -> getServer().getPlayer(id),
                        command -> getServer().dispatchCommand(getServer().getConsoleSender(), command), events,
                        groups::mark, toMainThread, getLogger()),
                "unlinked", new UnlinkedJobHandler(events, toMainThread)),
                // Resync jobs share one group report per batch.
                Map.of("resync", groups::resync, "punishment_action", staffActions, "deportation_action", staffActions), getLogger());
        // New each time the plugin enables, and kept through a reload, so the forum can tell servers sharing a key apart.
        UUID instance = UUID.randomUUID();
        StatusReporter status = new StatusReporter(forum, () -> statusSnapshot(toMainThread, clock, offered), clock, instance, getLogger());
        PunishmentSync punishmentSync = new PunishmentSync(forum, this.punishments, instance, clock, getLogger());
        VoteReporter votes = new VoteReporter(forum, LuckPermsPlayerLookup.create(luckPerms, getServer()), clock, getLogger());
        this.votes = votes;
        Poller poller = new Poller(forum, dispatcher, List.of(
                stopping -> {
                    groups.flush(stopping);
                    return false;
                },
                punishmentSync::run,
                stopping -> {
                    status.report();
                    return false;
                },
                // Last, so that slow lookups of voters' names don't keep the status report waiting.
                votes::run),
                new Backoff(() -> this.settings.get().pollIntervalSeconds()), offered, clock, getLogger());
        this.poller = poller;

        GroupChangeListener groupChanges = new GroupChangeListener(groups::mark);
        getServer().getPluginManager().registerEvents(groupChanges, this);
        groupChanges.subscribe(luckPerms, this);

        PollLoop loop = new PollLoop(background.craftLink(), poller, getLogger());
        LinkService links = new LinkService(forum, poller::state, background.requests(),
                () -> this.settings.get().linkRequestLimit(), ForumApi.REQUEST_TIMEOUT, getLogger());
        AppealCodes appealCodes = new AppealCodes(forum, poller::status, background.requests(), clock, getLogger());
        this.appeals = new AppealScreen(appealCodes::forBanned, this.messages);
        LinkReplies linkReplies = new LinkReplies(this.messages);
        StatusReplies statusReplies = new StatusReplies(this.messages, ZoneId.systemDefault());
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
            event.registrar().register(LinkCommand.create(links, linkReplies, this.messages, mainThread),
                    LinkCommand.DESCRIPTION);
            event.registrar().register(CraftLinkCommand.create(poller, status::sharedKey, punishmentSync::status, actions, votes::status, statusReplies,
                    () -> this.settings.get().forumUrl(), () -> reload(loop, status, punishmentSync, appealCodes, votes, background.reloads(), mainThread),
                    this.messages, mainThread), CraftLinkCommand.DESCRIPTION);
        });

        // Last before the first cycle, so that it already knows what this server can report.
        startModules();
        // The first cycle runs the handshake.
        loop.start();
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
        ModuleLifecycleManager<CraftLinkPlugin> started = this.modules;
        if (started != null) {
            // After the threads, not first: the CraftLink thread calls the modules, and a stopped module must not be called.
            started.stop();
        }
    }

    /** Where feature modules add the punishments they supply. */
    public @NotNull PunishmentRegistry punishments() {
        return this.punishments;
    }

    /** What a module adds to the ban screen. There from before the first module starts. */
    public @NotNull AppealScreen appeals() {
        return Objects.requireNonNull(this.appeals, "CraftLink isn't enabled");
    }

    /** Where a module puts the votes it receives. There from before the first module starts. */
    public @NotNull VoteReporter votes() {
        return Objects.requireNonNull(this.votes, "CraftLink isn't enabled");
    }

    /**
     * Starts the jars in the modules folder. A module that fails to start is logged and skipped. One whose classes
     * don't load, such as a jar for another version, stops the others from starting too, and is logged.
     */
    private void startModules() {
        try {
            Path folder = getDataFolder().toPath().resolve("modules");
            Files.createDirectories(folder);
            this.modules = new ModuleLifecycleManager<>(this, new ModuleLoader(folder));
            this.modules.start();
        } catch (IOException | LinkageError ex) {
            // One bad jar must not stop CraftLink.
            getLogger().log(Level.SEVERE, "Could not load the feature modules.", ex);
        }
        // Checked once all have started, because they start in no fixed order.
        if (this.punishments.labellerWithoutSource()) {
            getLogger().warning("The Deportation module needs the LibertyBans module, so deportations aren't sent to the forum.");
        }
    }

    /**
     * Paper's main-thread executor, keeping to the {@link Executor} contract: once this plugin is
     * disabled, Paper refuses tasks with its own exception, which becomes the standard
     * {@link RejectedExecutionException} the rest of CraftLink understands as "stopping". A task
     * handed over on the main thread itself, such as a command's reply to an answer already known,
     * runs there at once: it needs no scheduling, and still reaches the player after a disable.
     */
    private @NotNull Executor mainThreadExecutor() {
        Executor paper = getServer().getScheduler().getMainThreadExecutor(this);
        return task -> {
            if (getServer().isPrimaryThread()) {
                task.run();
                return;
            }
            try {
                paper.execute(task);
            } catch (IllegalPluginAccessException disabled) {
                throw new RejectedExecutionException(disabled);
            }
        };
    }

    /** The player counts and what staff can do here, read on the main thread; empty when it is too busy to answer in time. */
    private @NotNull Optional<ServerStatus> statusSnapshot(@NotNull Handoff mainThread, @NotNull Clock clock,
                                                           @NotNull Supplier<Set<String>> actions) {
        try {
            return Optional.of(mainThread.call(
                    () -> new ServerStatus(getServer().getOnlinePlayers().size(), getServer().getMaxPlayers(), actions.get()),
                    clock.instant().plus(STATUS_SNAPSHOT_LIMIT)));
        } catch (TimeoutException busy) {
            return Optional.empty();
        }
    }

    /**
     * The threads and connections CraftLink runs on: the CraftLink thread for cycles and the settings half
     * of reloads; a virtual thread per /link request or appeal code, so players never wait behind a cycle (LinkService
     * caps how many reach the forum at once); a thread for reload's file reads, which keeps reloads in
     * order; and the HTTP client.
     */
    private record Background(@NotNull ScheduledExecutorService craftLink, @NotNull ExecutorService requests,
                              @NotNull ExecutorService reloads, @NotNull HttpClient http) {

        /**
         * How long a stop waits for the cycle in progress to finish the job in hand and report it:
         * one request's limit. Main-thread handoffs are already called off, so only an HTTP request
         * or a LuckPerms load waits, each bounded by about this long. A staff action waiting on
         * another plugin may take longer; the interrupt then ends it, and nothing is reported.
         */
        private static final long GRACE_SECONDS = ForumApi.REQUEST_TIMEOUT.toSeconds();

        static @NotNull Background start(@NotNull ClassLoader pluginClassLoader) {
            ScheduledThreadPoolExecutor craftLink = new ScheduledThreadPoolExecutor(1,
                    threads(Thread.ofPlatform().name("CraftLink").daemon(true), pluginClassLoader));
            // A stop drops a cycle that is still waiting for its time, rather than running it.
            craftLink.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
            return new Background(
                    craftLink,
                    // A thread each, which costs little while waiting: LinkService allows each player one request
                    // and caps how many reach the forum at once, so the rest wait their turn here.
                    Executors.newThreadPerTaskExecutor(threads(Thread.ofVirtual().name("CraftLink request"), pluginClassLoader)),
                    // One thread, so two reloads in a row apply in the order they were typed.
                    Executors.newSingleThreadExecutor(
                            threads(Thread.ofPlatform().name("CraftLink reload").daemon(true), pluginClassLoader)),
                    // The client's own default executor: the CraftLink thread waits on each reply, so it can't also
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
            List<ExecutorService> threads = List.of(this.craftLink, this.requests, this.reloads);
            threads.forEach(ExecutorService::shutdown);
            try {
                this.craftLink.awaitTermination(GRACE_SECONDS, TimeUnit.SECONDS);
                // Interrupting the threads cancels their requests; the client closes once they have
                // stopped, so no cycle meets a closed client and mistakes it for an unreachable forum.
                threads.forEach(ExecutorService::shutdownNow);
                for (ExecutorService thread : threads) {
                    if (!thread.awaitTermination(GRACE_SECONDS, TimeUnit.SECONDS)) {
                        logger.severe("CraftLink's background threads did not stop in time.");
                        break;
                    }
                }
                this.http.shutdownNow();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                logger.log(Level.SEVERE, "Interrupted while stopping CraftLink's background threads.", ex);
            }
        }

        private static @NotNull ThreadFactory threads(Thread.@NotNull Builder builder, @NotNull ClassLoader pluginClassLoader) {
            ThreadFactory factory = builder.factory();
            return runnable -> {
                Thread thread = factory.newThread(runnable);
                thread.setContextClassLoader(pluginClassLoader);
                return thread;
            };
        }
    }

    /**
     * Reads both files on a background thread; a broken file keeps the previous settings in force.
     * The messages are swapped in on the main thread. The settings are swapped in on the CraftLink thread,
     * between cycles, and the loop reconnects with them at once: a cycle never sees settings change
     * half-way (claiming from one forum and reporting to another), and a reply to the old key can't
     * undo the new one.
     */
    private @NotNull CompletableFuture<Boolean> reload(@NotNull PollLoop loop, @NotNull StatusReporter status,
                                                       @NotNull PunishmentSync punishmentSync,
                                                       @NotNull AppealCodes appealCodes, @NotNull VoteReporter votes,
                                                       @NotNull Executor files,
                                                       @NotNull Executor mainThread) {
        return Stopping.supplyAsync(files, () -> {
            try {
                return new Reloaded(loadSettings(), loadMessages());
            } catch (IOException ex) {
                getLogger().log(Level.WARNING, "Reload failed; keeping the previous settings.", ex);
                return null;
            }
        }).thenApplyAsync(loaded -> {
            if (loaded != null) {
                this.messages.load(loaded.messages());
            }
            return loaded;
        }, mainThread).thenCompose(loaded -> loaded == null
                ? CompletableFuture.completedFuture(false)
                // Between cycles, on the CraftLink thread; the next cycle reconnects with a fresh backoff.
                : loop.reconnect(() -> {
                    this.settings.set(loaded.settings());
                    // The key may have changed, so what the forum said about the old one no longer holds.
                    status.forget();
                    punishmentSync.forget();
                    appealCodes.forget();
                    votes.forget();
                }).thenApply(done -> true));
    }

    private record Reloaded(@NotNull CraftLinkSettings settings, @NotNull ConfigurationNode messages) {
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
        return PluginFiles.load(getDataFolder().toPath(), "messages.yml", bundled("messages.yml")).withDefaults();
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
