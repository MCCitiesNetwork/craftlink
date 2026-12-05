package com.minecraftcitiesnetwork.craftlink;

import com.minecraftcitiesnetwork.craftlink.forum.ClaimedJobs;
import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.Handshake;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import com.minecraftcitiesnetwork.craftlink.forum.LinkCodeOutcome;
import com.minecraftcitiesnetwork.craftlink.forum.ServerStatus;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** A scripted ForumApi that records what was sent to it. Each reply is a supplier, so a test can make it throw. */
public final class FakeForumApi implements ForumApi {

    public static final Duration LEASE = Duration.ofSeconds(60);

    public Supplier<Handshake> handshake = () -> new Handshake(1, "Survival");
    public Supplier<ClaimedJobs> claim = () -> claimed(List.of());
    public Supplier<LinkCodeOutcome> linkCode = failing(ForumException.Kind.SERVER_ERROR);
    public Runnable groupReply = () -> { };
    public Runnable statusReply = () -> { };
    /** Whether a status reply says the key is shared. */
    public BooleanSupplier sharedKey = () -> false;
    public Runnable failReply = () -> { };
    public Runnable completeReply = () -> { };
    /** One entry per report: the player, name, sorted groups and sorted tracks. */
    public final List<String> reports = new ArrayList<>();
    public final List<ServerStatus> statuses = new ArrayList<>();
    public final List<UUID> instances = new ArrayList<>();
    public final List<Long> completed = new ArrayList<>();
    public final Map<Long, String> failed = new LinkedHashMap<>();
    public int handshakeCalls;
    public int claimCalls;
    public int linkCodeCalls;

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
        return this.claim.get();
    }

    @Override
    public void reportGroups(@NotNull UUID player, @Nullable String name, @NotNull Set<String> groups,
                             @NotNull Set<String> tracks) {
        this.reports.add(player + " " + name + " " + new TreeSet<>(groups) + " " + new TreeSet<>(tracks));
        this.groupReply.run();
    }

    @Override
    public boolean reportStatus(@NotNull ServerStatus status, @NotNull UUID instance) {
        this.statuses.add(status);
        this.instances.add(instance);
        this.statusReply.run();
        return this.sharedKey.getAsBoolean();
    }

    @Override
    public void complete(long jobId) {
        this.completeReply.run();
        this.completed.add(jobId);
    }

    @Override
    public void fail(long jobId, @NotNull String reason) {
        this.failReply.run();
        this.failed.put(jobId, reason);
    }
}
