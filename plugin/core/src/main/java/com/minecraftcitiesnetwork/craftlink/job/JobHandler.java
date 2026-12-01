package com.minecraftcitiesnetwork.craftlink.job;

import com.minecraftcitiesnetwork.craftlink.forum.Job;
import java.util.concurrent.CompletableFuture;
import org.jetbrains.annotations.NotNull;

/** Carries out one type of job. A failed future, or a thrown exception, reports the job as failed. */
@FunctionalInterface
public interface JobHandler {

    @NotNull CompletableFuture<Void> handle(@NotNull Job job);
}
