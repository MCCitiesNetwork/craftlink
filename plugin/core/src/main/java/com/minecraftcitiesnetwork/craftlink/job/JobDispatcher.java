package com.minecraftcitiesnetwork.craftlink.job;

import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.CancellationException;
import org.jetbrains.annotations.NotNull;

/**
 * Hands each job to the handler for its type, then tells the forum how it went. A handler's
 * failure is reported to the forum, which retries the job. Two things escape: a failure to tell the
 * forum, as a {@code ForumException}, so the poller can see an outage; and a stop, as a
 * {@link CancellationException}, which reports nothing.
 */
public final class JobDispatcher {

    private final ForumApi forum;
    private final Map<String, JobHandler> handlers;

    public JobDispatcher(@NotNull ForumApi forum, @NotNull Map<String, JobHandler> handlers) {
        this.forum = forum;
        this.handlers = Map.copyOf(handlers);
    }

    public void dispatch(@NotNull Job job, @NotNull Instant deadline) {
        JobHandler handler = this.handlers.get(job.type());
        if (handler == null) {
            // Most likely the forum is newer than this plugin.
            this.forum.fail(job.id(), "Unknown job type: " + job.type());
            return;
        }
        try {
            handler.handle(job, deadline);
        } catch (CancellationException ex) {
            throw ex;
        } catch (Exception ex) {
            this.forum.fail(job.id(), reasonOf(ex));
            return;
        }
        this.forum.complete(job.id());
    }

    private static @NotNull String reasonOf(@NotNull Exception failure) {
        String message = failure.getMessage();
        return message != null ? message : failure.getClass().getSimpleName();
    }
}
