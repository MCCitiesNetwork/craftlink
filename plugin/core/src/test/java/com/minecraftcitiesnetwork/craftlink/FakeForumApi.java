package com.minecraftcitiesnetwork.craftlink;

import com.minecraftcitiesnetwork.craftlink.forum.ClaimedJobs;
import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.GroupReport;
import com.minecraftcitiesnetwork.craftlink.forum.GroupResult;
import com.minecraftcitiesnetwork.craftlink.forum.Handshake;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import com.minecraftcitiesnetwork.craftlink.forum.LinkCodeOutcome;
import com.minecraftcitiesnetwork.craftlink.forum.ServerStatus;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;
import org.jetbrains.annotations.NotNull;

/** A scripted ForumApi that records what was sent to it. Each reply is a supplier, so a test can make it throw. */
public final class FakeForumApi implements ForumApi {

    public static final Duration LEASE = Duration.ofSeconds(60);

    public Supplier<Handshake> handshake = () -> new Handshake(1, "Survival", true);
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
    public int linkCodeCalls;
    public int groupBatches;
    public int completeBatches;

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
    public @NotNull ClaimedJobs claimJobs(int limit) {
        this.claimCalls++;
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
}
