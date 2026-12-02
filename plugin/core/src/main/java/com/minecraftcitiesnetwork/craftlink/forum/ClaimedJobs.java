package com.minecraftcitiesnetwork.craftlink.forum;

import java.time.Duration;
import java.util.List;
import org.jetbrains.annotations.NotNull;

/** Jobs the forum now holds for this server, and for how long: another server may take them after the lease. */
public record ClaimedJobs(@NotNull List<Job> jobs, @NotNull Duration lease) {
}
