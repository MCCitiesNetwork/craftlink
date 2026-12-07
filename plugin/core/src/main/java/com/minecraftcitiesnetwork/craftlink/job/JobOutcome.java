package com.minecraftcitiesnetwork.craftlink.job;

import org.jetbrains.annotations.NotNull;

/** How one job of a batch went, as a {@link BatchJobHandler} reports it. */
public sealed interface JobOutcome {

    /** The work is done: the job is reported done. */
    JobOutcome DONE = new Done();
    /** Nothing was decided: the job is not reported, and comes back when its lease runs out. */
    JobOutcome LEFT = new Left();

    /** The work couldn't be done: the forum retries the job, up to its limit. */
    static @NotNull JobOutcome failed(@NotNull String reason) {
        return new Failed(reason);
    }

    record Done() implements JobOutcome {
    }

    record Left() implements JobOutcome {
    }

    record Failed(@NotNull String reason) implements JobOutcome {
    }
}
