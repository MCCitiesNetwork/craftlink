package com.minecraftcitiesnetwork.craftlink.job;

import com.minecraftcitiesnetwork.craftlink.forum.Job;
import java.util.function.BooleanSupplier;
import java.util.List;
import org.jetbrains.annotations.NotNull;

/**
 * Carries out all of a claimed batch's jobs of one type together, on the CraftLink thread, so they
 * can share requests to the forum. Throwing an outage leaves them all unreported.
 */
@FunctionalInterface
public interface BatchJobHandler {

    /**
     * @param mayStart asked before each job: when it says no (out of lease, or stopping), the rest are left
     * @return one outcome per job, in order
     */
    @NotNull List<JobOutcome> handleAll(@NotNull List<Job> jobs, @NotNull BooleanSupplier mayStart);

    /**
     * Whether a job may wait on another plugin for long. Such jobs run last, once the others are
     * reported, one at a time, and each is reported at once: so they can't outlast the others' lease.
     */
    default boolean slow() {
        return false;
    }
}
