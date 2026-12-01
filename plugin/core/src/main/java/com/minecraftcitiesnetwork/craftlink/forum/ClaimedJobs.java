package com.minecraftcitiesnetwork.craftlink.forum;

import java.util.List;
import org.jetbrains.annotations.NotNull;

/** The jobs this server now holds, and how long it holds them for. */
public record ClaimedJobs(@NotNull List<Job> jobs, int leaseSeconds) {

    public ClaimedJobs {
        jobs = List.copyOf(jobs);
    }
}
