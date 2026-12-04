package com.minecraftcitiesnetwork.craftlink.job;

import com.minecraftcitiesnetwork.craftlink.forum.Job;
import java.time.Instant;
import org.jetbrains.annotations.NotNull;

/**
 * Carries out one type of job, on the CraftLink thread. Throwing reports the job as failed, and the
 * forum retries it, except for an outage, which {@link JobDispatcher} leaves unreported.
 */
@FunctionalInterface
public interface JobHandler {

    /**
     * @param deadline when this server's hold on the job runs out; work that hasn't started by then
     *                 must not run, since another server may take the job
     */
    void handle(@NotNull Job job, @NotNull Instant deadline) throws Exception;
}
