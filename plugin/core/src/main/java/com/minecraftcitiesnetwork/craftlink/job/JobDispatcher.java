package com.minecraftcitiesnetwork.craftlink.job;

import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.logging.Logger;
import org.jetbrains.annotations.NotNull;

/**
 * Hands each job to the handler for its type, then tells the forum how it went. A handler's
 * failure is reported to the forum, which retries the job, up to a limit. An outage
 * ({@link ForumException#isOutage}) from the handler or from reporting a failure is not the job's
 * failure: it escapes without a report and uses up no attempt, and the job comes back when its
 * lease runs out. A stop escapes too, as a {@link CancellationException}, and
 * also reports nothing.
 *
 * <p>Once a job's work has run, the job is owed a "done" report until the forum takes one, so it
 * never runs twice here: a report that doesn't land is sent again at the start of the next cycle,
 * and a job claimed again in the meantime is reported without running. The forum accepts a late
 * report as long as no other server has claimed the job since, and otherwise says so, which counts
 * as done: so every owed report ends once one gets through. In an outage (the forum unreachable or
 * the key rejected), the report is thrown and waits for it; any other failure, which may be about
 * this one job, keeps it owed with one warning and doesn't hold up the rest. Owed reports live in
 * memory, so a restart before the forum is back loses them. The poller sends a limited number each
 * cycle and stops claiming while many are owed, so a forum that keeps turning them down can't make
 * the set, or each cycle, grow without end.
 */
public final class JobDispatcher {

    private final ForumApi forum;
    private final Map<String, JobHandler> handlers;
    private final Logger logger;
    // Jobs whose work ran here but whose report hasn't landed, oldest first. Only used on the CraftLink thread.
    private final Set<Long> owed = new LinkedHashSet<>();

    public JobDispatcher(@NotNull ForumApi forum, @NotNull Map<String, JobHandler> handlers, @NotNull Logger logger) {
        this.forum = forum;
        this.handlers = Map.copyOf(handlers);
        this.logger = logger;
    }

    public void dispatch(@NotNull Job job, @NotNull Instant deadline) {
        if (this.owed.contains(job.id())) {
            // Claimed again after its lease ran out: the work already ran here.
            reportDone(job.id());
            return;
        }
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
        reportDone(job.id());
    }

    /**
     * Sends up to {@code limit} of the reports that didn't land before, oldest first, so a forum that
     * keeps turning them down costs each cycle a fixed number of requests. One that fails again goes
     * to the back, so it can't hold up the ones behind it. A server error ends the round: if it is
     * the whole forum failing, one request is enough. Throws when the forum can't be reached, keeping
     * them owed in the same order.
     */
    public void sendOwedReports(int limit) {
        for (long jobId : this.owed.stream().limit(limit).toList()) {
            boolean goOn = reportDone(jobId);
            if (this.owed.remove(jobId)) {
                this.owed.add(jobId);
            }
            if (!goOn) {
                return;
            }
        }
    }

    /** How many jobs ran here without their report landing yet. */
    public int owedCount() {
        return this.owed.size();
    }

    /** Returns false after a server error, when the forum may be failing as a whole. */
    private boolean reportDone(long jobId) {
        try {
            this.forum.complete(jobId);
            this.owed.remove(jobId);
            return true;
        } catch (ForumException failure) {
            boolean newlyOwed = this.owed.add(jobId);
            if (ForumException.isOutage(failure)) {
                throw failure;
            }
            if (newlyOwed) {
                this.logger.warning("Could not tell the forum that job " + jobId + " is done (" + failure.getMessage()
                        + "). Trying again each sync; it won't run again here meanwhile.");
            }
            return failure.kind() != ForumException.Kind.SERVER_ERROR;
        }
    }

    private static @NotNull String reasonOf(@NotNull Exception failure) {
        String message = failure.getMessage();
        return message != null ? message : failure.getClass().getSimpleName();
    }
}
