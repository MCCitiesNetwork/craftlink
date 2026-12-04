package com.minecraftcitiesnetwork.craftlink.job;

import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.CancellationException;
import org.jetbrains.annotations.NotNull;

/**
 * Hands each job to the handler for its type, then tells the forum how it went. A handler's
 * failure is reported to the forum, which retries the job, up to a limit. An outage
 * ({@link ForumException#isOutage}), from the handler or from telling the forum, is not the job's
 * failure: it escapes without a report and uses up no attempt, and the job comes back when its
 * lease runs out. A stop escapes too, as a {@link CancellationException}, and
 * also reports nothing.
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
            if (ForumException.isOutage(ex)) {
                throw (RuntimeException) ex;
            }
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
