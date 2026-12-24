package com.minecraftcitiesnetwork.craftlink;

import com.minecraftcitiesnetwork.craftlink.forum.AppealCode;
import com.minecraftcitiesnetwork.craftlink.forum.ClaimedJobs;
import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.GroupReport;
import com.minecraftcitiesnetwork.craftlink.forum.GroupResult;
import com.minecraftcitiesnetwork.craftlink.forum.Handshake;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import com.minecraftcitiesnetwork.craftlink.forum.LinkCodeOutcome;
import com.minecraftcitiesnetwork.craftlink.forum.OpenPunishmentPage;
import com.minecraftcitiesnetwork.craftlink.forum.PunishmentBatch;
import com.minecraftcitiesnetwork.craftlink.forum.PunishmentLease;
import com.minecraftcitiesnetwork.craftlink.forum.PunishmentReply;
import com.minecraftcitiesnetwork.craftlink.forum.PunishmentResult;
import com.minecraftcitiesnetwork.craftlink.forum.ServerStatus;
import com.minecraftcitiesnetwork.craftlink.forum.VoteResult;
import com.minecraftcitiesnetwork.craftlink.punishment.ActionAnswer;
import com.minecraftcitiesnetwork.craftlink.punishment.HistoryCursor;
import com.minecraftcitiesnetwork.craftlink.punishment.OpenPunishment;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentRecord;
import com.minecraftcitiesnetwork.craftlink.vote.VoteRecord;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Assertions;

/** A scripted ForumApi that records what was sent to it. Each reply is a supplier, so a test can make it throw. */
public final class FakeForumApi implements ForumApi {

    public static final Duration LEASE = Duration.ofSeconds(60);

    public Supplier<Handshake> handshake = () -> new Handshake(1, "Survival", true, true, true, true, true);
    public Supplier<ClaimedJobs> claim = () -> claimed(List.of());
    public Supplier<LinkCodeOutcome> linkCode = failing(ForumException.Kind.SERVER_ERROR);
    /** Runs once per group batch, so it can throw for the whole batch. */
    public Runnable groupReply = () -> { };
    /** Each report's result. */
    public Function<GroupReport, GroupResult> groupResults = report -> GroupResult.TAKEN;
    public Runnable statusReply = () -> { };
    /** Whether a status reply says the key is shared. */
    public BooleanSupplier sharedKey = () -> false;
    public Runnable failReply = () -> { };
    /** Runs once per batch of job reports, so it can throw for the whole batch. */
    public Runnable completeReply = () -> { };
    /** One entry per report: the player, name, sorted groups and sorted tracks. */
    public final List<String> reports = new ArrayList<>();
    public final List<ServerStatus> statuses = new ArrayList<>();
    public final List<UUID> instances = new ArrayList<>();
    public final List<Long> completed = new ArrayList<>();
    public final Map<Long, String> failed = new LinkedHashMap<>();
    public int handshakeCalls;
    public int claimCalls;
    public final List<Integer> claimLimits = new ArrayList<>();
    /** The types of each claim. */
    public final List<Set<String>> claimTypes = new ArrayList<>();
    public int linkCodeCalls;
    /** Runs before each answer is taken, so it can throw. */
    public Consumer<Long> answerGate = jobId -> { };
    /** Every answer the forum took, in order. */
    public final List<Map.Entry<Long, ActionAnswer>> answers = new ArrayList<>();
    public Supplier<Optional<AppealCode>> appealCode = Optional::empty;
    /** The players codes were asked for. */
    public final List<UUID> appealCodeRequests = Collections.synchronizedList(new ArrayList<>());
    public int groupBatches;
    public int completeBatches;

    public Supplier<PunishmentLease> lease = () -> new PunishmentLease.Granted(null, true);
    /** The answer to a batch, or null when {@link #punishmentResults} decides. It can throw, too. */
    public @Nullable Supplier<PunishmentReply> punishmentReply;
    /** Runs for each batch before it is stored, so it can throw for some. */
    public Consumer<PunishmentBatch> punishmentGate = batch -> { };
    /** Each punishment's result, when {@link #punishmentReply} is null. */
    public Function<PunishmentRecord, PunishmentResult> punishmentResults = record -> new PunishmentResult.Stored();
    /** Every batch received, also one the forum then refused. */
    public final List<PunishmentBatch> punishmentBatches = new ArrayList<>();
    /** What the forum holds as open before any batch. */
    public List<OpenPunishment> open = List.of();
    public int openPageSize = 500;
    public int openCalls;
    /** The {@code after} of each open request. */
    public final List<Long> openAfters = new ArrayList<>();
    /** The labels of each lease request. */
    public final List<Set<String>> leaseLabels = new ArrayList<>();
    /** Each source and instance named in a lease request or a batch, once. */
    public final Set<String> punishmentSenders = new TreeSet<>();
    /** Decides which stored punishments have ended. */
    public Clock clock = Clock.systemUTC();
    private final Map<Long, PunishmentRecord> stored = new LinkedHashMap<>();
    private final Set<Long> removed = new TreeSet<>();
    private @Nullable HistoryCursor cursor;
    private boolean readEnded;

    /** Whether the forum is new enough to take votes. */
    public boolean takesVotes = true;
    /** Runs for each batch of votes before it is taken, so it can throw for some. */
    public Consumer<List<VoteRecord>> voteGate = batch -> { };
    /** Each vote's result. */
    public Function<VoteRecord, VoteResult> voteResults = vote -> new VoteResult.Done();
    /** Every batch of votes received, also one the forum then refused. */
    public final List<List<VoteRecord>> voteBatches = new ArrayList<>();
    /** The votes the forum took, by ID, so one sent twice is here once. */
    public final Map<UUID, VoteRecord> votes = new LinkedHashMap<>();

    /** A reply that throws this kind of failure. */
    public static <T> @NotNull Supplier<T> failing(ForumException.@NotNull Kind kind) {
        return () -> {
            throw new ForumException(kind, kind.name());
        };
    }

    /** A call that throws this kind of failure. */
    public static @NotNull Runnable failingCall(ForumException.@NotNull Kind kind) {
        return failing(kind)::get;
    }

    public static @NotNull ClaimedJobs claimed(@NotNull List<Job> jobs) {
        return new ClaimedJobs(jobs, LEASE);
    }

    @Override
    public @NotNull Handshake handshake() {
        this.handshakeCalls++;
        return this.handshake.get();
    }

    @Override
    public @NotNull LinkCodeOutcome requestLinkCode(@NotNull UUID player, @NotNull String name) {
        this.linkCodeCalls++;
        return this.linkCode.get();
    }

    @Override
    public @NotNull ClaimedJobs claimJobs(int limit, @NotNull Set<String> types) {
        this.claimCalls++;
        this.claimTypes.add(types);
        this.claimLimits.add(limit);
        return this.claim.get();
    }

    @Override
    public @NotNull List<GroupResult> reportGroups(@NotNull List<GroupReport> batch) {
        this.groupBatches++;
        this.groupReply.run();
        List<GroupResult> results = new ArrayList<>();
        for (GroupReport report : batch) {
            this.reports.add(report.player() + " " + report.name() + " " + new TreeSet<>(report.groups()) + " "
                    + new TreeSet<>(report.tracks()));
            results.add(this.groupResults.apply(report));
        }
        return results;
    }

    @Override
    public boolean reportStatus(@NotNull ServerStatus status, @NotNull UUID instance) {
        this.statuses.add(status);
        this.instances.add(instance);
        this.statusReply.run();
        return this.sharedKey.getAsBoolean();
    }

    @Override
    public void complete(@NotNull List<Long> jobIds) {
        this.completeBatches++;
        this.completeReply.run();
        this.completed.addAll(jobIds);
    }

    @Override
    public void fail(long jobId, @NotNull String reason) {
        this.failReply.run();
        this.failed.put(jobId, reason);
    }

    @Override
    public void answer(long jobId, @NotNull ActionAnswer answer) {
        this.answerGate.accept(jobId);
        this.answers.add(Map.entry(jobId, answer));
    }

    @Override
    public @NotNull Optional<AppealCode> requestAppealCode(@NotNull UUID player, @NotNull String name, @NotNull Duration limit) {
        this.appealCodeRequests.add(player);
        return this.appealCode.get();
    }

    /** A lease as the forum would give it: with the last cursor sent, and a full read until a batch ended it. */
    public @NotNull PunishmentLease leaseFromBatches() {
        return new PunishmentLease.Granted(this.cursor, !this.readEnded);
    }

    @Override
    public @NotNull PunishmentLease leasePunishments(@NotNull String source, @NotNull UUID instance, @NotNull Set<String> labels) {
        this.leaseLabels.add(labels);
        this.punishmentSenders.add(source + " " + instance);
        return this.lease.get();
    }

    @Override
    public @NotNull OpenPunishmentPage openPunishments(@NotNull String source, long after) {
        this.openCalls++;
        this.openAfters.add(after);
        Map<Long, OpenPunishment> held = new TreeMap<>();
        this.open.forEach(punishment -> held.put(punishment.id(), punishment));
        held.keySet().removeAll(this.removed);
        this.stored.values().forEach(record -> {
            if (record.open(this.clock.instant())) {
                held.put(record.id(), new OpenPunishment(record.id(), record.type(), record.reason(), record.endsAt()));
            } else {
                held.remove(record.id());
            }
        });
        List<OpenPunishment> rest = held.values().stream().filter(punishment -> punishment.id() > after).toList();
        return new OpenPunishmentPage(rest.stream().limit(this.openPageSize).toList(), rest.size() > this.openPageSize);
    }

    @Override
    public @NotNull PunishmentReply reportPunishments(@NotNull String source, @NotNull UUID instance, @NotNull PunishmentBatch batch) {
        Assertions.assertFalse(batch.punishments().isEmpty() && batch.removed().isEmpty() && batch.cursor() == null
                && !batch.historyEnd(), "the forum refuses a batch with nothing in it");
        Assertions.assertTrue(batch.punishments().size() <= BATCH_LIMIT && batch.removed().size() <= BATCH_LIMIT);
        this.punishmentBatches.add(batch);
        this.punishmentSenders.add(source + " " + instance);
        if (this.punishmentReply != null) {
            return this.punishmentReply.get();
        }
        this.punishmentGate.accept(batch);
        List<PunishmentResult> results = new ArrayList<>();
        for (PunishmentRecord record : batch.punishments()) {
            PunishmentResult result = this.punishmentResults.apply(record);
            if (result instanceof PunishmentResult.Stored) {
                this.stored.put(record.id(), record);
                this.removed.remove(record.id());
            }
            results.add(result);
        }
        batch.removed().forEach(id -> {
            this.stored.remove(id);
            this.removed.add(id);
        });
        // Neither passes a punishment that failed to store.
        boolean allStored = results.stream().noneMatch(PunishmentResult.StoreFailed.class::isInstance);
        if (batch.cursor() != null && allStored) {
            this.cursor = batch.cursor();
        }
        this.readEnded |= batch.historyEnd() && allStored;
        return new PunishmentReply.Results(results);
    }

    @Override
    public @NotNull Optional<List<VoteResult>> reportVotes(@NotNull List<VoteRecord> batch) {
        if (!this.takesVotes) {
            return Optional.empty();
        }
        Assertions.assertTrue(!batch.isEmpty() && batch.size() <= BATCH_LIMIT, "the forum refuses an empty or a longer batch");
        this.voteBatches.add(batch);
        this.voteGate.accept(batch);
        List<VoteResult> results = new ArrayList<>();
        for (VoteRecord vote : batch) {
            VoteResult result = this.voteResults.apply(vote);
            if (result instanceof VoteResult.Done) {
                this.votes.put(vote.id(), vote);
            }
            results.add(result);
        }
        return Optional.of(results);
    }
}
