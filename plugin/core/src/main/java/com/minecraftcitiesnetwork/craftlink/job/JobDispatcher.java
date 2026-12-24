package com.minecraftcitiesnetwork.craftlink.job;

import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import com.minecraftcitiesnetwork.craftlink.punishment.ActionAnswer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.logging.Logger;
import org.jetbrains.annotations.NotNull;

/**
 * Runs a claimed batch of jobs, each by the handler for its type, then tells the forum how it went:
 * the jobs whose work is done in one report at the end, and each failure on its own. Jobs of a type
 * with a {@link BatchJobHandler} run together, after the others, so they can share requests. Jobs of
 * a {@link BatchJobHandler#slow slow} one run last, once the others are reported, one at a time. A
 * handler's failure is reported to the forum, which retries the job, up to a limit. An outage
 * ({@link ForumException#isOutage}) from a handler or from reporting a failure is not the job's
 * failure: it escapes without a report and uses up no attempt, and the job comes back when its lease
 * runs out. A stop escapes too, as a {@link CancellationException}, and also reports nothing. Either
 * way, the jobs done before it are still reported.
 *
 * <p>Once a job's work has run, the job is owed a "done" report until the forum takes one, so it
 * never runs twice here: a report that doesn't land is sent again at the start of the next cycle,
 * and a job claimed again in the meantime is reported without running. The forum accepts a late
 * report as long as no other server has claimed the job since, and otherwise leaves the job to that
 * server, which counts as done: so every owed report ends once one gets through. In an outage (the
 * forum unreachable or the key rejected), the report is thrown and waits for it; any other failure
 * keeps the jobs owed with one warning and doesn't hold up the rest. Owed reports live in memory, so a
 * restart before the forum is back loses them. The poller sends a limited number each cycle and stops
 * claiming while many are owed, so a forum that keeps turning them down can't make the set, or each
 * cycle, grow without end. The answer to a staff action is owed in the same way, and kept whole.
 */
public final class JobDispatcher {

    private final ForumApi forum;
    private final Map<String, JobHandler> handlers;
    private final Map<String, BatchJobHandler> batchHandlers;
    private final Logger logger;
    // Jobs whose work ran here but whose report hasn't landed, oldest first. Only used on the CraftLink thread.
    private final Set<Long> owed = new LinkedHashSet<>();
    // The same for staff actions, with the answer each one ended in.
    private final Map<Long, ActionAnswer> owedAnswers = new LinkedHashMap<>();

    public JobDispatcher(@NotNull ForumApi forum, @NotNull Map<String, JobHandler> handlers,
                         @NotNull Map<String, BatchJobHandler> batchHandlers, @NotNull Logger logger) {
        this.forum = forum;
        this.handlers = Map.copyOf(handlers);
        this.batchHandlers = Map.copyOf(batchHandlers);
        this.logger = logger;
    }

    /**
     * Runs the jobs, then reports the ones done in one request, then runs and reports the slow ones.
     *
     * @param deadline when this server's hold on the jobs runs out, for the handlers
     * @param mayStart asked before each job, and before each batch type: when it says no, no more start
     *                 (out of lease, or stopping), and the rest come back when the lease runs out
     * @param maySlowStart the same for the slow ones, which need more of the lease
     */
    public void run(@NotNull List<Job> jobs, @NotNull Instant deadline, @NotNull BooleanSupplier mayStart,
                    @NotNull BooleanSupplier maySlowStart) {
        List<Long> done = new ArrayList<>();
        List<Job> slow = new ArrayList<>();
        try {
            Map<String, List<Job>> batches = new LinkedHashMap<>();
            for (Job job : jobs) {
                if (!mayStart.getAsBoolean()) {
                    break;
                }
                if (this.owed.contains(job.id())) {
                    // Claimed again after its lease ran out: the work already ran here.
                    done.add(job.id());
                } else if (this.owedAnswers.containsKey(job.id()) || isSlow(job)) {
                    slow.add(job);
                } else if (this.batchHandlers.containsKey(job.type())) {
                    batches.computeIfAbsent(job.type(), type -> new ArrayList<>()).add(job);
                } else if (runOne(job, deadline)) {
                    done.add(job.id());
                }
            }
            for (Map.Entry<String, List<Job>> batch : batches.entrySet()) {
                if (!mayStart.getAsBoolean()) {
                    break;
                }
                runBatch(batch.getValue(), this.batchHandlers.get(batch.getKey()).handleAll(batch.getValue(), mayStart), done);
            }
        } catch (RuntimeException ex) {
            try {
                reportDone(done);
            } catch (RuntimeException reportFailure) {
                ex.addSuppressed(reportFailure);
            }
            throw ex;
        }
        reportDone(done);
        for (Job job : slow) {
            if (!maySlowStart.getAsBoolean()) {
                return;
            }
            runSlow(job, maySlowStart);
        }
    }

    private boolean isSlow(@NotNull Job job) {
        BatchJobHandler handler = this.batchHandlers.get(job.type());
        return handler != null && handler.slow();
    }

    private void runSlow(@NotNull Job job, @NotNull BooleanSupplier mayStart) {
        ActionAnswer owedAnswer = this.owedAnswers.get(job.id());
        if (owedAnswer != null) {
            // Claimed again after its lease ran out: it was decided here already.
            sendAnswer(job.id(), owedAnswer);
            return;
        }
        List<Long> done = new ArrayList<>();
        runBatch(List.of(job), this.batchHandlers.get(job.type()).handleAll(List.of(job), mayStart), done);
        reportDone(done);
    }

    /** Returns whether the job's work is done. Failures are reported; an outage or a stop is thrown. */
    private boolean runOne(@NotNull Job job, @NotNull Instant deadline) {
        JobHandler handler = this.handlers.get(job.type());
        if (handler == null) {
            // Most likely the forum is newer than this plugin.
            this.forum.fail(job.id(), "Unknown job type: " + job.type());
            return false;
        }
        try {
            handler.handle(job, deadline);
            return true;
        } catch (CancellationException ex) {
            throw ex;
        } catch (Exception ex) {
            if (ForumException.isOutage(ex)) {
                throw (RuntimeException) ex;
            }
            this.forum.fail(job.id(), reasonOf(ex));
            return false;
        }
    }

    private void runBatch(@NotNull List<Job> jobs, @NotNull List<JobOutcome> outcomes, @NotNull List<Long> done) {
        for (int i = 0; i < jobs.size(); i++) {
            switch (outcomes.get(i)) {
                case JobOutcome.Done ignored -> done.add(jobs.get(i).id());
                case JobOutcome.Failed failed -> this.forum.fail(jobs.get(i).id(), failed.reason());
                case JobOutcome.Left ignored -> { }
                case JobOutcome.Answered answered -> sendAnswer(jobs.get(i).id(), answered.answer());
            }
        }
    }

    /**
     * Sends up to {@code limit} of the reports that didn't land before, oldest first, in one request.
     * When the forum turns them down, the oldest goes to the back, so on a forum that takes one report
     * at a time, a job it keeps turning down can't hold up the ones behind it. Throws when the forum
     * can't be reached, keeping them owed in the same order. Up to {@code limit} answers to staff
     * actions follow by the same rules, each in a request of its own.
     */
    public void sendOwedReports(int limit) {
        sendOwedDone(limit);
        for (Map.Entry<Long, ActionAnswer> answer : List.copyOf(this.owedAnswers.entrySet()).stream().limit(limit).toList()) {
            if (!sendAnswer(answer.getKey(), answer.getValue())) {
                this.owedAnswers.remove(answer.getKey());
                this.owedAnswers.put(answer.getKey(), answer.getValue());
                return;
            }
        }
    }

    private void sendOwedDone(int limit) {
        if (this.owed.isEmpty()) {
            return;
        }
        List<Long> jobIds = this.owed.stream().limit(limit).toList();
        try {
            this.forum.complete(jobIds);
            jobIds.forEach(this.owed::remove);
        } catch (ForumException failure) {
            if (ForumException.isOutage(failure)) {
                throw failure;
            }
            this.owed.remove(jobIds.get(0));
            this.owed.add(jobIds.get(0));
        }
    }

    /** How many jobs ran here without their report landing yet. */
    public int owedCount() {
        return this.owed.size() + this.owedAnswers.size();
    }

    /** Reports these jobs done. Until the forum takes the report they are owed; an outage is thrown. */
    private void reportDone(@NotNull List<Long> jobIds) {
        if (jobIds.isEmpty()) {
            return;
        }
        // Jobs claimed again while owed were warned about when they first became owed.
        List<Long> newlyOwed = jobIds.stream().filter(id -> !this.owed.contains(id)).toList();
        this.owed.addAll(jobIds);
        try {
            this.forum.complete(jobIds);
            jobIds.forEach(this.owed::remove);
        } catch (ForumException failure) {
            if (ForumException.isOutage(failure)) {
                throw failure;
            }
            if (newlyOwed.isEmpty()) {
                return;
            }
            this.logger.warning("Could not tell the forum that jobs " + newlyOwed + " are done (" + failure.getMessage()
                    + "). Trying again each sync; they won't run again here meanwhile.");
        }
    }

    /** Returns whether the forum took the answer. Until it does, the answer is owed; an outage is thrown. */
    private boolean sendAnswer(long jobId, @NotNull ActionAnswer answer) {
        boolean newlyOwed = this.owedAnswers.putIfAbsent(jobId, answer) == null;
        try {
            this.forum.answer(jobId, answer);
            this.owedAnswers.remove(jobId);
            return true;
        } catch (ForumException failure) {
            if (ForumException.isOutage(failure)) {
                throw failure;
            }
            if (newlyOwed) {
                this.logger.warning("Could not tell the forum how staff action " + jobId + " went (" + failure.getMessage()
                        + "). Trying again each sync; it won't run again here meanwhile.");
            }
            return false;
        }
    }

    private static @NotNull String reasonOf(@NotNull Exception failure) {
        String message = failure.getMessage();
        return message != null ? message : failure.getClass().getSimpleName();
    }
}
