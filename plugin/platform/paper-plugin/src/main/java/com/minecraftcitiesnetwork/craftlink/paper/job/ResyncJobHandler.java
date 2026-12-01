package com.minecraftcitiesnetwork.craftlink.paper.job;

import com.minecraftcitiesnetwork.craftlink.forum.Job;
import com.minecraftcitiesnetwork.craftlink.job.JobHandler;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import org.jetbrains.annotations.NotNull;

/** The forum asked for a player's groups again: load them from LuckPerms and report them now. */
public final class ResyncJobHandler implements JobHandler {

    private final Function<UUID, CompletableFuture<Void>> resync;

    public ResyncJobHandler(@NotNull Function<UUID, CompletableFuture<Void>> resync) {
        this.resync = resync;
    }

    @Override
    public @NotNull CompletableFuture<Void> handle(@NotNull Job job) {
        return this.resync.apply(job.player());
    }
}
