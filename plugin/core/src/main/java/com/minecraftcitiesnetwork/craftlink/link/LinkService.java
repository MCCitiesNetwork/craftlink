package com.minecraftcitiesnetwork.craftlink.link;

import com.minecraftcitiesnetwork.craftlink.Stopping;
import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.LinkCodeOutcome;
import com.minecraftcitiesnetwork.craftlink.poll.ConnectionStatus;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jetbrains.annotations.NotNull;

/**
 * Asks the forum for a link code when a player types /link. The request runs on its own executor,
 * not the CraftLink thread, so a player never waits behind a sync cycle. A player has at most one request
 * in flight: typing /link again while one is waiting shares its result, so nobody can fill the queue.
 */
public final class LinkService {

    private final ForumApi forum;
    private final Supplier<ConnectionStatus.State> state;
    private final Executor requests;
    private final Logger logger;
    private final Map<UUID, CompletableFuture<LinkResult>> inFlight = new ConcurrentHashMap<>();

    public LinkService(@NotNull ForumApi forum, @NotNull Supplier<ConnectionStatus.State> state,
                       @NotNull Executor requests, @NotNull Logger logger) {
        this.forum = forum;
        this.state = state;
        this.requests = requests;
        this.logger = logger;
    }

    /** Every outcome, an unexpected error included, is a {@link LinkResult}; fails only when CraftLink is stopping. */
    public @NotNull CompletableFuture<LinkResult> requestLink(@NotNull UUID player, @NotNull String name) {
        ConnectionStatus.State current = this.state.get();
        if (current.needsReload()) {
            return CompletableFuture.completedFuture(new LinkResult.Unavailable());
        }
        // NOT_CONNECTED still asks: the forum may be back before the next poll notices.
        CompletableFuture<LinkResult> fresh = new CompletableFuture<>();
        CompletableFuture<LinkResult> waiting = this.inFlight.putIfAbsent(player, fresh);
        if (waiting != null) {
            return waiting;
        }
        fresh.whenComplete((result, ex) -> this.inFlight.remove(player, fresh));
        Stopping.supplyAsync(this.requests, () -> request(player, name)).whenComplete((result, ex) -> {
            if (ex == null) {
                fresh.complete(result);
            } else {
                fresh.completeExceptionally(ex);
            }
        });
        return fresh;
    }

    private @NotNull LinkResult request(@NotNull UUID player, @NotNull String name) {
        try {
            return switch (this.forum.requestLinkCode(player, name)) {
                case LinkCodeOutcome.Issued issued -> new LinkResult.Issued(issued.url());
                case LinkCodeOutcome.AlreadyLinked linked -> new LinkResult.AlreadyLinked(linked.forumUsername());
            };
        } catch (ForumException failure) {
            return failure.kind() == ForumException.Kind.UNREACHABLE || failure.kind() == ForumException.Kind.SERVER_ERROR
                    ? new LinkResult.Unreachable()
                    : new LinkResult.Unavailable();
        } catch (CancellationException stopping) {
            throw stopping;
        } catch (RuntimeException | LinkageError bug) {
            // The player still gets an answer; staff get the cause.
            this.logger.log(Level.SEVERE, "/link failed unexpectedly for " + name, bug);
            return new LinkResult.Unavailable();
        }
    }
}
