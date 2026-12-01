package com.minecraftcitiesnetwork.craftlink.job;

import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.jetbrains.annotations.NotNull;

/**
 * Hands each job to the handler for its type, then tells the forum how it went. A handler's
 * failure is reported to the forum, which retries the job. The returned future fails only when
 * the forum itself can't be told, so the poller can see an outage.
 */
public final class JobDispatcher {

    private final ForumApi forum;
    private final Map<String, JobHandler> handlers;

    public JobDispatcher(@NotNull ForumApi forum, @NotNull Map<String, JobHandler> handlers) {
        this.forum = forum;
        this.handlers = Map.copyOf(handlers);
    }

    public @NotNull CompletableFuture<Void> dispatch(@NotNull Job job) {
        JobHandler handler = this.handlers.get(job.type());
        if (handler == null) {
            // Most likely the forum is newer than this plugin.
            return this.forum.fail(job.id(), "Unknown job type: " + job.type());
        }
        CompletableFuture<Void> handled;
        try {
            handled = handler.handle(job);
        } catch (RuntimeException ex) {
            handled = CompletableFuture.failedFuture(ex);
        }
        return handled
                .handle((ignored, ex) -> ex == null ? this.forum.complete(job.id()) : this.forum.fail(job.id(), reasonOf(ex)))
                .thenCompose(report -> report);
    }

    private static @NotNull String reasonOf(@NotNull Throwable failure) {
        Throwable cause = failure instanceof CompletionException && failure.getCause() != null ? failure.getCause() : failure;
        String message = cause.getMessage();
        return message != null ? message : cause.getClass().getSimpleName();
    }
}
