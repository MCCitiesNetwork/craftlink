package com.minecraftcitiesnetwork.craftlink.paper.job;

import com.minecraftcitiesnetwork.craftlink.api.event.PlayerUnlinkedEvent;
import com.minecraftcitiesnetwork.craftlink.forum.ForumJson;
import com.minecraftcitiesnetwork.craftlink.forum.ForumUser;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import com.minecraftcitiesnetwork.craftlink.job.JobHandler;
import com.minecraftcitiesnetwork.craftlink.poll.Handoff;
import java.time.Instant;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import org.bukkit.event.Event;
import org.jetbrains.annotations.NotNull;

/**
 * An account was unlinked on the forum: fires {@link PlayerUnlinkedEvent} on the main thread, if
 * that thread starts it before the job's deadline.
 */
public final class UnlinkedJobHandler implements JobHandler {

    private final Consumer<Event> events;
    private final Handoff mainThread;

    public UnlinkedJobHandler(@NotNull Consumer<Event> events, @NotNull Handoff mainThread) {
        this.events = events;
        this.mainThread = mainThread;
    }

    /** Throws when the payload lacks the forum account; the dispatcher fails the job. */
    @Override
    public void handle(@NotNull Job job, @NotNull Instant deadline) throws TimeoutException {
        ForumUser forumUser = ForumJson.forumUser(job.payload());
        this.mainThread.run(() -> this.events.accept(
                new PlayerUnlinkedEvent(job.player(), job.playerName(), forumUser.id(), forumUser.username())),
                deadline);
    }
}
