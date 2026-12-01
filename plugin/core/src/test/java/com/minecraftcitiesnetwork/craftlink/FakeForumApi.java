package com.minecraftcitiesnetwork.craftlink;

import com.minecraftcitiesnetwork.craftlink.forum.ClaimedJobs;
import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.GroupReportOutcome;
import com.minecraftcitiesnetwork.craftlink.forum.Handshake;
import com.minecraftcitiesnetwork.craftlink.forum.LinkCodeOutcome;
import com.minecraftcitiesnetwork.craftlink.forum.ServerStatus;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** A scripted ForumApi that records what was sent to it. */
public final class FakeForumApi implements ForumApi {

    public Supplier<CompletableFuture<Handshake>> handshake =
            () -> CompletableFuture.completedFuture(new Handshake(1, "0.1.0", "Survival"));
    public Supplier<CompletableFuture<ClaimedJobs>> claim =
            () -> CompletableFuture.completedFuture(new ClaimedJobs(List.of(), 60));
    public Supplier<CompletableFuture<LinkCodeOutcome>> linkCode = () -> failing(ForumException.Kind.SERVER_ERROR);
    public Supplier<CompletableFuture<Void>> completeReply = () -> CompletableFuture.completedFuture(null);
    public Supplier<CompletableFuture<GroupReportOutcome>> groupReply =
            () -> CompletableFuture.completedFuture(new GroupReportOutcome.Applied());
    /** One entry per report: the player, name, sorted groups and sorted tracks. */
    public final List<String> reports = new ArrayList<>();
    public final List<ServerStatus> statuses = new ArrayList<>();
    public final List<Long> completed = new ArrayList<>();
    public final Map<Long, String> failed = new LinkedHashMap<>();
    public int handshakeCalls;
    public int claimCalls;
    public int linkCodeCalls;

    public static <T> @NotNull CompletableFuture<T> failing(ForumException.@NotNull Kind kind) {
        return CompletableFuture.failedFuture(new ForumException(kind, kind.name()));
    }

    @Override
    public @NotNull CompletableFuture<Handshake> handshake() {
        this.handshakeCalls++;
        return this.handshake.get();
    }

    @Override
    public @NotNull CompletableFuture<LinkCodeOutcome> requestLinkCode(@NotNull UUID player, @NotNull String name) {
        this.linkCodeCalls++;
        return this.linkCode.get();
    }

    @Override
    public @NotNull CompletableFuture<ClaimedJobs> claimJobs(int limit) {
        this.claimCalls++;
        return this.claim.get();
    }

    @Override
    public @NotNull CompletableFuture<GroupReportOutcome> reportGroups(@NotNull UUID player, @Nullable String name,
                                                                     @NotNull Set<String> groups,
                                                                     @NotNull Set<String> tracks) {
        this.reports.add(player + " " + name + " " + new TreeSet<>(groups) + " " + new TreeSet<>(tracks));
        return this.groupReply.get();
    }

    @Override
    public @NotNull CompletableFuture<Void> reportStatus(@NotNull ServerStatus status) {
        this.statuses.add(status);
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public @NotNull CompletableFuture<Void> complete(long jobId) {
        this.completed.add(jobId);
        return this.completeReply.get();
    }

    @Override
    public @NotNull CompletableFuture<Void> fail(long jobId, @NotNull String reason) {
        this.failed.put(jobId, reason);
        return CompletableFuture.completedFuture(null);
    }
}
