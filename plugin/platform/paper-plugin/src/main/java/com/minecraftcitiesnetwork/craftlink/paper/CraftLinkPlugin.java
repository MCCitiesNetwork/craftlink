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
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.event.node.NodeMutateEvent;
import net.luckperms.api.model.user.User;
import net.luckperms.api.node.Node;
import net.luckperms.api.node.NodeType;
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

    private final AtomicReference<CraftLinkSettings> settings = new AtomicReference<>();
    private final MessageContainer messages = new MessageContainer();
    // The one background thread: polling, HTTP replies and file reloads. Shut down in onDisable.
    private @Nullable ScheduledExecutorService executor;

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

        ClassLoader pluginClassLoader = getClass().getClassLoader();
        ScheduledExecutorService pool = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "CraftLink");
            thread.setContextClassLoader(pluginClassLoader);
            thread.setDaemon(true);
            return thread;
        });
        this.executor = pool;
        Executor mainThread = getServer().getScheduler().getMainThreadExecutor(this);

        HttpClient http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(10))
                .executor(pool)
                .build();
        ForumApi forum = new HttpForumApi(http, () -> this.settings.get().connection());

        // LuckPerms is a required dependency, so it is loaded before this plugin enables.
        LuckPerms luckPerms = LuckPermsProvider.get();
        GroupReporter groups = new GroupReporter(forum, new LuckPermsGroupSource(luckPerms), getLogger());
        Consumer<Event> events = event -> getServer().getPluginManager().callEvent(event);
        JobDispatcher dispatcher = new JobDispatcher(forum, Map.of(
                "linked", new LinkedJobHandler(this.settings, this.messages, id -> getServer().getPlayer(id),
                        command -> getServer().dispatchCommand(getServer().getConsoleSender(), command), events,
                        groups::mark, mainThread),
                "unlinked", new UnlinkedJobHandler(events, mainThread),
                "resync", job -> groups.resync(job.player())));
        StatusReporter status = new StatusReporter(forum, () -> CompletableFuture.supplyAsync(() -> new ServerStatus(
                getServer().getOnlinePlayers().size(), getServer().getMaxPlayers()), mainThread), Clock.systemUTC());
        Poller poller = new Poller(forum, dispatcher, List.of(groups::flush, status::report),
                new Backoff(() -> this.settings.get().pollIntervalSeconds()), Clock.systemDefaultZone(), getLogger());

        getServer().getPluginManager().registerEvents(new GroupChangeListener(groups::mark), this);
        // Fires only on the server where the change was made, so one server reports it. Only group
        // membership (inheritance nodes) changes what is reported; permissions and meta don't.
        luckPerms.getEventBus().subscribe(this, NodeMutateEvent.class, event -> {
            if (event.isUser() && !inheritance(event.getDataBefore()).equals(inheritance(event.getDataAfter()))) {
                groups.mark(((User) event.getTarget()).getUniqueId(), null);
            }
        });

        LinkService links = new LinkService(forum, poller::state);
        LinkReplies linkReplies = new LinkReplies(this.messages);
        StatusReplies statusReplies = new StatusReplies(this.messages, ZoneId.systemDefault());
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
            event.registrar().register(LinkCommand.create(links, linkReplies, this.messages, mainThread),
                    LinkCommand.DESCRIPTION);
            event.registrar().register(CraftLinkCommand.create(poller, statusReplies,
                    () -> this.settings.get().forumUrl(), () -> reload(pool, mainThread), this.messages, mainThread),
                    CraftLinkCommand.DESCRIPTION);
        });

        // The first cycle runs the handshake.
        pool.execute(new PollLoop(pool, poller, getLogger())::run);
    }

    @Override
    public void onDisable() {
        ScheduledExecutorService pool = this.executor;
        if (pool == null) {
            return;
        }
        pool.shutdownNow();
        try {
            if (!pool.awaitTermination(10, TimeUnit.SECONDS)) {
                getLogger().severe("CraftLink's background thread did not stop in time.");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            getLogger().log(Level.SEVERE, "Interrupted while stopping CraftLink's background thread.", ex);
        }
    }

    private static @NotNull Set<Node> inheritance(@NotNull Set<Node> nodes) {
        return nodes.stream().filter(node -> node.getType() == NodeType.INHERITANCE).collect(Collectors.toSet());
    }

    /** Runs a cycle, then schedules the next after the delay the poller asks for. Cycles never overlap. */
    private record PollLoop(@NotNull ScheduledExecutorService pool, @NotNull Poller poller, @NotNull Logger logger) {

        void run() {
            this.poller.pollOnce().thenAccept(delay -> {
                try {
                    this.pool.schedule(this::run, delay, TimeUnit.SECONDS);
                } catch (RejectedExecutionException stopping) {
                    // The plugin is shutting down; there is nothing to schedule.
                    this.logger.fine("Not scheduling another poll: CraftLink is stopping.");
                }
            });
        }
    }

    /**
     * Reads both files off the main thread and swaps them in on it, only when both loaded. A broken
     * file leaves the previous settings in force.
     */
    private @NotNull CompletableFuture<Boolean> reload(@NotNull Executor io, @NotNull Executor mainThread) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return new Loaded(loadSettings(), loadMessages());
            } catch (IOException ex) {
                getLogger().log(Level.WARNING, "Reload failed; keeping the previous settings.", ex);
                return null;
            }
        }, io).thenApplyAsync(loaded -> {
            if (loaded == null) {
                return false;
            }
            this.settings.set(loaded.settings());
            this.messages.load(loaded.messages());
            return true;
        }, mainThread);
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
