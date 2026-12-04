package com.minecraftcitiesnetwork.craftlink.link;

import com.minecraftcitiesnetwork.craftlink.Stopping;
import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.LinkCodeOutcome;
import com.minecraftcitiesnetwork.craftlink.poll.ConnectionStatus;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jetbrains.annotations.NotNull;

/**
 * Asks the forum for a link code when a player types /link. The request runs on its own executor,
 * not the CraftLink thread, so a player never waits behind a sync cycle. A player has at most one request
 * in flight: typing /link again while one is waiting shares its result, so nobody can pile them up.
 *
 * <p>At most {@code limit} requests wait on the forum at once, so a forum that hangs isn't sent a
 * connection per online player. The others take their turn in order; one that gets no turn within
 * {@code slotWait} is answered as if the forum can't be reached. The limit is read for each request,
 * so a reload takes effect at once: requests already waiting finish on the limit they started with.
 */
public final class LinkService {

    private final ForumApi forum;
    private final Supplier<ConnectionStatus.State> state;
    private final Executor requests;
    private final Logger logger;
    private final IntSupplier limit;
    private final Duration slotWait;
    private final Map<UUID, CompletableFuture<LinkResult>> inFlight = new ConcurrentHashMap<>();
    private final AtomicReference<Slots> slots = new AtomicReference<>();

    /**
     * @param limit how many requests may wait on the forum at once, read for each request; below 1 counts as 1
     * @param slotWait how long a request waits for its turn before the player is told the forum can't be reached
     */
    public LinkService(@NotNull ForumApi forum, @NotNull Supplier<ConnectionStatus.State> state,
                       @NotNull Executor requests, @NotNull IntSupplier limit, @NotNull Duration slotWait,
                       @NotNull Logger logger) {
        this.forum = forum;
        this.state = state;
        this.requests = requests;
        this.limit = limit;
        this.slotWait = slotWait;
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

    /** Runs on the request executor: waits for a turn, then asks the forum. */
    private @NotNull LinkResult request(@NotNull UUID player, @NotNull String name) {
        Semaphore turns = currentSlots();
        try {
            if (!turns.tryAcquire(this.slotWait.toNanos(), TimeUnit.NANOSECONDS)) {
                return new LinkResult.Unreachable();
            }
        } catch (InterruptedException ex) {
            throw Stopping.interrupted(ex);
        }
        try {
            return askForum(player, name);
        } finally {
            turns.release();
        }
    }

    /** The slots for the current limit, made afresh when a reload changed it. */
    private @NotNull Semaphore currentSlots() {
        int size = Math.max(1, this.limit.getAsInt());
        return this.slots.updateAndGet(current -> current != null && current.size() == size
                ? current
                : new Slots(size, new Semaphore(size, true))).turns();
    }

    private record Slots(int size, @NotNull Semaphore turns) {
    }

    private @NotNull LinkResult askForum(@NotNull UUID player, @NotNull String name) {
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
