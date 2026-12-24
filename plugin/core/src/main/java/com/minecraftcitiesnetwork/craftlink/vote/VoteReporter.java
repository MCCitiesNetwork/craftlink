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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
 * dislikes one site's name, is sent in ever smaller parts. The vote that then fails alone makes its site suspect: the
 * site's votes are left out of the batches, and one is tried now and then, until one gets through.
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
    private final Map<UUID, Wait> voteWaits = new HashMap<>();
    // Votes that failed a request alone. Never sent with others, also when their site is fine.
    private final Set<UUID> failedAlone = new HashSet<>();
    // By site: those whose last vote failed a request alone, and when to try another.
    private final Map<String, Wait> suspectSites = new HashMap<>();
    // Smaller after a batch failed as a whole, until batches get through again.
    private int batchLimit = ForumApi.BATCH_LIMIT;
    // Batches and votes that go alone take turns while there are both.
    private boolean aloneNext;
    // Each is logged once, until it is over.
    private boolean unsupportedLogged;
    private boolean notStoredLogged;

    /** Twice as long after each failure. */
    private record Wait(int failures, @NotNull Instant until) {

        static @NotNull Wait after(@Nullable Wait before, @NotNull Instant now) {
            int failures = before == null ? 1 : before.failures() + 1;
            // The shift is capped, so it can't overflow.
            Duration wait = FIRST_WAIT.multipliedBy(1L << Math.min(failures - 1, 10));
            return new Wait(failures, now.plus(wait.compareTo(LONGEST_WAIT) < 0 ? wait : LONGEST_WAIT));
        }

        static boolean over(@Nullable Wait wait, @NotNull Instant now) {
            return wait == null || !now.isBefore(wait.until());
        }
    }

    /** The votes that can be sent now, oldest first. */
    private record Ready(@NotNull List<VoteRecord> together, @NotNull List<VoteRecord> alone) {

        boolean isEmpty() {
            return this.together.isEmpty() && this.alone.isEmpty();
        }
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
     * Runs one cycle. An outage of the lookup is thrown, once everything that could be done is done. A failure of the
     * forum is thrown only when it is about more than these votes: a rejected key, or a wait that was asked for.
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
        this.voteWaits.clear();
        this.failedAlone.clear();
        this.suspectSites.clear();
        this.batchLimit = ForumApi.BATCH_LIMIT;
        this.unsupportedLogged = false;
        this.notStoredLogged = false;
    }

    /** What is kept about votes that have left the queue is of no more use. */
    private void forgetGone(@NotNull List<PendingVote> waiting) {
        if (!this.voteWaits.isEmpty()) {
            Set<UUID> ids = waiting.stream().map(PendingVote::id).collect(Collectors.toSet());
            this.voteWaits.keySet().retainAll(ids);
            this.failedAlone.retainAll(ids);
        }
        if (!this.suspectSites.isEmpty()) {
            this.suspectSites.keySet().retainAll(waiting.stream().map(PendingVote::site).collect(Collectors.toSet()));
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

    /** Sends one batch, or one vote alone. Returns whether more can go right away. */
    private boolean send(@NotNull VoteQueue votes) {
        Ready ready = ready(votes);
        if (ready.isEmpty()) {
            return false;
        }
        boolean alone = ready.together().isEmpty() || this.aloneNext && !ready.alone().isEmpty();
        // The fewest failures first, so that one bad vote doesn't speak for its whole site.
        List<VoteRecord> batch = alone
                ? ready.alone().stream().sorted(Comparator.comparing(this::failures)).limit(1).toList()
                : ready.together().stream().limit(this.batchLimit).toList();
        this.aloneNext = !alone;
        Optional<List<VoteResult>> results;
        try {
            results = this.forum.reportVotes(batch);
        } catch (ForumException failure) {
            if (failure.kind() == ForumException.Kind.KEY_REJECTED) {
                throw failure;
            }
            // Also when the forum seems unreachable: it answered this cycle's other requests, and a firewall may drop
            // a request it dislikes. In a real outage the next cycle finds out before it gets here.
            turnedDown(batch, failure);
            if (!alone && batch.size() == 1) {
                // Found. A vote tried alone says nothing about a search still going on.
                this.batchLimit = ForumApi.BATCH_LIMIT;
            }
            if (failure.retryAfter() != null) {
                // The poller waits as long as was asked.
                throw failure;
            }
            return false;
        }
        if (results.isEmpty()) {
            unsupported();
            return false;
        }
        if (!alone) {
            this.batchLimit = Math.min(ForumApi.BATCH_LIMIT, this.batchLimit * 2);
        }
        for (VoteRecord vote : batch) {
            this.suspectSites.remove(vote.site());
            this.failedAlone.remove(vote.id());
        }
        return settle(votes, batch, results.get()) && !ready(votes).isEmpty();
    }

    private @NotNull Ready ready(@NotNull VoteQueue votes) {
        Instant now = this.clock.instant();
        Ready ready = new Ready(new ArrayList<>(), new ArrayList<>());
        for (PendingVote vote : votes.waiting()) {
            Wait site = this.suspectSites.get(vote.site());
            if (vote.player() == null || vote.playerName() == null
                    || !Wait.over(this.voteWaits.get(vote.id()), now) || !Wait.over(site, now)) {
                continue;
            }
            (site != null || this.failedAlone.contains(vote.id()) ? ready.alone() : ready.together())
                    .add(new VoteRecord(vote.id(), vote.player(), vote.playerName(), vote.site(), vote.votedAt()));
        }
        return ready;
    }

    private int failures(@NotNull VoteRecord vote) {
        Wait wait = this.voteWaits.get(vote.id());
        return wait == null ? 0 : wait.failures();
    }

    /** The forum answered for none of these. One of them may be why. */
    private void turnedDown(@NotNull List<VoteRecord> batch, @NotNull ForumException failure) {
        if (batch.size() > 1) {
            this.batchLimit = batch.size() / 2;
            return;
        }
        VoteRecord vote = batch.getFirst();
        Instant now = this.clock.instant();
        boolean knownBad = !this.failedAlone.add(vote.id());
        this.voteWaits.compute(vote.id(), (id, before) -> Wait.after(before, now));
        Wait siteWait = this.suspectSites.get(vote.site());
        if (siteWait == null && knownBad) {
            // Others from its site have got through since it first failed, so it is only this vote.
            return;
        }
        this.suspectSites.put(vote.site(), Wait.after(siteWait, now));
        if (siteWait == null) {
            // The site's name is whatever was sent, so it can't be let write lines of its own.
            this.logger.warning("Votes from the site " + vote.site().replaceAll("\\p{Cntrl}", "?") + " can't be sent: "
                    + failure.getMessage() + ". They are kept and tried again.");
        }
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
        Instant now = this.clock.instant();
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
                    this.voteWaits.compute(vote.id(), (id, before) -> Wait.after(before, now));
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
}
