package com.minecraftcitiesnetwork.craftlink.paper.job;

import com.minecraftcitiesnetwork.craftlink.api.event.PlayerUnlinkedEvent;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import com.minecraftcitiesnetwork.craftlink.job.JobHandler;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import org.bukkit.event.Event;
import org.jetbrains.annotations.NotNull;

/** An account was unlinked on the forum: fires {@link PlayerUnlinkedEvent} on the main thread. */
public final class UnlinkedJobHandler implements JobHandler {

    private final Consumer<Event> events;
    private final Executor mainThread;

    public UnlinkedJobHandler(@NotNull Consumer<Event> events, @NotNull Executor mainThread) {
        this.events = events;
        this.mainThread = mainThread;
    }

    @Override
    public @NotNull CompletableFuture<Void> handle(@NotNull Job job) {
        ForumUser forumUser;
        try {
            forumUser = ForumUser.from(job);
        } catch (IllegalArgumentException ex) {
            return CompletableFuture.failedFuture(ex);
        }
        return CompletableFuture.runAsync(() -> this.events.accept(
                new PlayerUnlinkedEvent(job.player(), job.playerName(), forumUser.id(), forumUser.username())),
                this.mainThread);
    }
}
