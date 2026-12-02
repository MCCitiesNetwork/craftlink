package com.minecraftcitiesnetwork.craftlink.paper.job;

import com.minecraftcitiesnetwork.craftlink.api.event.PlayerUnlinkedEvent;
import com.minecraftcitiesnetwork.craftlink.forum.ForumJson;
import com.minecraftcitiesnetwork.craftlink.forum.ForumUser;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import com.minecraftcitiesnetwork.craftlink.job.JobHandler;
import com.minecraftcitiesnetwork.craftlink.poll.Handoff;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import org.bukkit.event.Event;
import org.jetbrains.annotations.NotNull;

/**
 * An account was unlinked on the forum: fires {@link PlayerUnlinkedEvent} on the main thread, if
 * that thread gets to it before the job's deadline.
 */
public final class UnlinkedJobHandler implements JobHandler {

    private final Consumer<Event> events;
    private final Executor mainThread;
    private final Clock clock;

    public UnlinkedJobHandler(@NotNull Consumer<Event> events, @NotNull Executor mainThread, @NotNull Clock clock) {
        this.events = events;
        this.mainThread = mainThread;
        this.clock = clock;
    }

    /** Throws when the payload lacks the forum account; the dispatcher fails the job. */
    @Override
    public void handle(@NotNull Job job, @NotNull Instant deadline) throws TimeoutException, InterruptedException {
        ForumUser forumUser = ForumJson.forumUser(job.payload());
        Handoff.run(this.mainThread, () -> this.events.accept(
                new PlayerUnlinkedEvent(job.player(), job.playerName(), forumUser.id(), forumUser.username())),
                Duration.between(this.clock.instant(), deadline));
    }
}
