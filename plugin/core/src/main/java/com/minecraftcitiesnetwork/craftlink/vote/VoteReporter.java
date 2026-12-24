package com.minecraftcitiesnetwork.craftlink.vote;

import com.minecraftcitiesnetwork.craftlink.Outage;
import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.VoteResult;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Finds out whose the waiting votes are, and sends them to the forum. A vote leaves the queue only when nobody with
 * its name has ever joined, or when the forum has answered for it, so an outage loses none.
 *
 * <p>A vote that keeps failing never holds up the others. A name whose lookup failed goes behind the other names. A
 * vote the forum couldn't store waits longer after each try. A batch that failed as a whole, such as when a firewall
 * dislikes one site's name, is sent in ever smaller parts, and the vote that then fails alone is only sent alone again.
 *
 * <p>Runs on the CraftLink thread. The queue comes and goes with the module that receives votes.
 */
public final class VoteReporter {

    /** Different names looked up in one cycle. */
    private static final int LOOKUPS = ForumApi.BATCH_LIMIT;
    /** No lookup starts later than this in a cycle, so that slow ones don't keep the forum's jobs waiting. */
    private static final Duration LOOKUP_TIME = Duration.ofSeconds(10);
    private static final Duration FIRST_WAIT = Duration.ofMinutes(1);
    private static final Duration LONGEST_WAIT = Duration.ofHours(1);

    private final ForumApi forum;
    private final PlayerLookup players;
    private final Clock clock;
    private final Logger logger;
    // Null while no module receives votes.
    private volatile @Nullable VoteQueue queue;

    // By name in small letters: lookups that failed.
    private final Map<String, Integer> lookupFailures = new HashMap<>();
    // By vote: those the forum couldn't take, and when to try again.
    private final Map<UUID, Postponed> postponed = new HashMap<>();
    // Smaller after a batch failed as a whole, until batches get through again.
    private int batchLimit = ForumApi.BATCH_LIMIT;
    // After a vote sent alone failed, which may be the forum's fault: when to send again.
    private @Nullable Instant retryAt;
    // Each is logged once, until it is over.
    private boolean unsupportedLogged;
    private boolean turnedDownLogged;
    private boolean notStoredLogged;

    /** @param alone whether it failed a whole request, so it is never sent with others */
    private record Postponed(int failures, @NotNull Instant until, boolean alone) {
    }

    public VoteReporter(@NotNull ForumApi forum, @NotNull PlayerLookup players, @NotNull Clock clock, @NotNull Logger logger) {
        this.forum = forum;
        this.players = players;
        this.clock = clock;
        this.logger = logger;
    }

    /** Safe from any thread. @param queue where a module adds votes, or null when it stops */
    public void queue(@Nullable VoteQueue queue) {
        this.queue = queue;
    }

    /** Safe from any thread. Null when no module receives votes. */
    public @Nullable VoteStatus status() {
        VoteQueue current = this.queue;
        return current == null ? null : new VoteStatus(current.size(), current.lastReceived());
    }

    /**
     * Runs one cycle. An outage of the forum or of the lookup is thrown, once everything that could be done is done.
     *
     * @return whether more is waiting, so the next cycle can start soon
     */
    public boolean run(@NotNull BooleanSupplier stopping) {
        VoteQueue votes = this.queue;
        if (votes == null || stopping.getAsBoolean()) {
            return false;
        }
        votes.tidy();
        forgetGone(votes.waiting());
        boolean more = false;
        Outage lookupDown = null;
        try {
            more = lookUp(votes, stopping);
        } catch (PlayerLookup.Unavailable outage) {
            // Votes whose player is known can still go.
            lookupDown = outage;
        }
        if (!stopping.getAsBoolean()) {
            more |= send(votes);
        }
        if (lookupDown != null) {
            throw lookupDown;
        }
        return more;
    }

    /** New settings are in force: forgets what the forum said. On the CraftLink thread, between cycles. */
    public void forget() {
        this.postponed.clear();
        this.batchLimit = ForumApi.BATCH_LIMIT;
        this.retryAt = null;
        this.unsupportedLogged = false;
        this.turnedDownLogged = false;
        this.notStoredLogged = false;
    }

    /** What is kept about votes that have left the queue is of no more use. */
    private void forgetGone(@NotNull List<PendingVote> waiting) {
        if (!this.postponed.isEmpty()) {
            this.postponed.keySet().retainAll(waiting.stream().map(PendingVote::id).collect(Collectors.toSet()));
        }
        if (!this.lookupFailures.isEmpty()) {
            this.lookupFailures.keySet().retainAll(waiting.stream().map(VoteReporter::nameKey).collect(Collectors.toSet()));
        }
    }

    // Looking up

    /** Returns whether more names are waiting to be looked up. */
    private boolean lookUp(@NotNull VoteQueue votes, @NotNull BooleanSupplier stopping) {
        Map<String, List<PendingVote>> byName = new LinkedHashMap<>();
        votes.waiting().stream().filter(vote -> vote.player() == null)
                .forEach(vote -> byName.computeIfAbsent(nameKey(vote), name -> new ArrayList<>()).add(vote));
        List<String> names = byName.keySet().stream()
                .sorted(Comparator.comparing(name -> this.lookupFailures.getOrDefault(name, 0))).limit(LOOKUPS).toList();
        Instant end = this.clock.instant().plus(LOOKUP_TIME);
        for (String name : names) {
            if (stopping.getAsBoolean() || !this.clock.instant().isBefore(end)) {
                return false;
            }
            settle(votes, byName.get(name), find(name, byName.get(name).getFirst().typedName()));
        }
        return byName.size() > names.size();
    }

    private @NotNull Optional<PlayerLookup.Found> find(@NotNull String key, @NotNull String typedName) {
        try {
            return this.players.find(typedName);
        } catch (CancellationException stop) {
            throw stop;
        } catch (RuntimeException failure) {
            this.lookupFailures.merge(key, 1, Integer::sum);
            throw failure instanceof PlayerLookup.Unavailable outage ? outage
                    : new PlayerLookup.Unavailable("Looking up a voter failed: " + failure, failure);
        }
    }

    private void settle(@NotNull VoteQueue votes, @NotNull List<PendingVote> ofOneName, @NotNull Optional<PlayerLookup.Found> found) {
        if (found.isEmpty()) {
            this.logger.fine("Not counting a vote for " + ofOneName.getFirst().typedName() + ", who has never joined.");
            votes.remove(ofOneName.stream().map(PendingVote::id).toList());
            return;
        }
        for (PendingVote vote : ofOneName) {
            votes.found(vote.id(), found.get().player(), VoteText.name(found.get().name()).orElse(vote.typedName()));
        }
    }

    private static @NotNull String nameKey(@NotNull PendingVote vote) {
        return vote.typedName().toLowerCase(Locale.ROOT);
    }

    // Sending

    /** Sends one batch. Returns whether more can go right away. */
    private boolean send(@NotNull VoteQueue votes) {
        Instant now = this.clock.instant();
        if (this.retryAt != null && now.isBefore(this.retryAt)) {
            return false;
        }
        List<VoteRecord> ready = votes.waiting().stream().filter(vote -> mayGo(vote.id(), now))
                .flatMap(vote -> record(vote).stream()).toList();
        List<VoteRecord> batch = ready.stream().filter(vote -> !alone(vote.id())).limit(this.batchLimit).toList();
        if (batch.isEmpty()) {
            batch = ready.stream().limit(1).toList();
        }
        if (batch.isEmpty()) {
            return false;
        }
        Optional<List<VoteResult>> results;
        try {
            results = this.forum.reportVotes(batch);
        } catch (ForumException failure) {
            if (ForumException.isOutage(failure)) {
                throw failure;
            }
            turnedDown(batch, failure);
            return false;
        }
        this.retryAt = null;
        if (results.isEmpty()) {
            unsupported();
            return false;
        }
        this.batchLimit = Math.min(ForumApi.BATCH_LIMIT, this.batchLimit * 2);
        this.turnedDownLogged = false;
        return settle(votes, batch, results.get()) && ready.size() > batch.size();
    }

    private boolean mayGo(@NotNull UUID vote, @NotNull Instant now) {
        Postponed waits = this.postponed.get(vote);
        return waits == null || !now.isBefore(waits.until());
    }

    private boolean alone(@NotNull UUID vote) {
        Postponed waits = this.postponed.get(vote);
        return waits != null && waits.alone();
    }

    /** Empty while its player isn't known. */
    private static @NotNull Optional<VoteRecord> record(@NotNull PendingVote vote) {
        return vote.player() == null || vote.playerName() == null ? Optional.empty()
                : Optional.of(new VoteRecord(vote.id(), vote.player(), vote.playerName(), vote.site(), vote.votedAt()));
    }

    /** The forum can be reached, but answered for none of these. One of them may be why. */
    private void turnedDown(@NotNull List<VoteRecord> batch, @NotNull ForumException failure) {
        if (!this.turnedDownLogged) {
            this.turnedDownLogged = true;
            this.logger.warning("Sending votes failed: " + failure.getMessage() + ". They are kept and tried again.");
        }
        if (batch.size() > 1) {
            this.batchLimit = batch.size() / 2;
            return;
        }
        postpone(batch.getFirst().id(), true);
        this.retryAt = this.clock.instant().plus(FIRST_WAIT);
    }

    private void unsupported() {
        if (!this.unsupportedLogged) {
            this.unsupportedLogged = true;
            this.logger.warning("The forum's CraftLink add-on is too old to take votes, so they are kept here. Update it, "
                    + "then run /craftlink reload.");
        }
    }

    /** Returns whether the forum could store them all. */
    private boolean settle(@NotNull VoteQueue votes, @NotNull List<VoteRecord> batch, @NotNull List<VoteResult> results) {
        List<UUID> answered = new ArrayList<>();
        boolean allStored = true;
        for (int i = 0; i < batch.size(); i++) {
            VoteRecord vote = batch.get(i);
            switch (results.get(i)) {
                case VoteResult.Done ignored -> answered.add(vote.id());
                case VoteResult.Refused refused -> {
                    answered.add(vote.id());
                    this.logger.warning("The forum refused a vote by " + vote.name() + ", so it isn't counted: " + refused.code() + ".");
                }
                case VoteResult.StoreFailed ignored -> {
                    allStored = false;
                    postpone(vote.id(), false);
                }
            }
        }
        votes.remove(answered);
        if (!allStored && !this.notStoredLogged) {
            this.logger.warning("The forum couldn't store some votes; see its error log. They are kept and tried again.");
        }
        this.notStoredLogged = !allStored;
        return allStored;
    }

    private void postpone(@NotNull UUID vote, boolean alone) {
        Postponed before = this.postponed.get(vote);
        int failures = before == null ? 1 : before.failures() + 1;
        // Twice as long each time. The shift is capped, so it can't overflow.
        Duration wait = FIRST_WAIT.multipliedBy(1L << Math.min(failures - 1, 10));
        this.postponed.put(vote, new Postponed(failures,
                this.clock.instant().plus(wait.compareTo(LONGEST_WAIT) < 0 ? wait : LONGEST_WAIT), alone));
    }
}
