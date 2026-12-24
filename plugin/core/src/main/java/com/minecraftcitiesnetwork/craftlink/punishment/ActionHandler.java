package com.minecraftcitiesnetwork.craftlink.punishment;

import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.ForumJson;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import com.minecraftcitiesnetwork.craftlink.job.BatchJobHandler;
import com.minecraftcitiesnetwork.craftlink.job.JobOutcome;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jetbrains.annotations.NotNull;

/**
 * Carries out what staff asked for on the forum, for both kinds of action. Each one ends in a final
 * answer or is left: when it can't be told what happened, nothing is reported, and the job comes back
 * when its lease runs out. One that is left doesn't affect the next.
 */
public final class ActionHandler implements BatchJobHandler {

    private static final String JOB_SUFFIX = "_action";
    private static final String DEPORTATION = "deportation";

    private final PunishmentRegistry registry;
    private final Supplier<Set<String>> offered;
    private final Clock clock;
    private final Logger logger;

    /** @param offered the actions this server takes, read for each job: a setting may have changed since it was claimed */
    public ActionHandler(@NotNull PunishmentRegistry registry, @NotNull Supplier<Set<String>> offered, @NotNull Clock clock,
                         @NotNull Logger logger) {
        this.registry = registry;
        this.offered = offered;
        this.clock = clock;
        this.logger = logger;
    }

    @Override
    public boolean slow() {
        return true;
    }

    @Override
    public @NotNull List<JobOutcome> handleAll(@NotNull List<Job> jobs, @NotNull BooleanSupplier mayStart) {
        List<JobOutcome> outcomes = new ArrayList<>();
        for (Job job : jobs) {
            outcomes.add(mayStart.getAsBoolean() ? handle(job) : JobOutcome.LEFT);
        }
        return outcomes;
    }

    /** Throws only when CraftLink is stopping. */
    private @NotNull JobOutcome handle(@NotNull Job job) {
        try {
            return carryOut(job);
        } catch (CancellationException stopping) {
            throw stopping;
        } catch (PunishmentSource.Unavailable unavailable) {
            this.logger.warning("Staff action " + job.id() + " from the forum isn't settled: " + unavailable.getMessage()
                    + ". It is tried again when the forum hands it out again.");
        } catch (RuntimeException | LinkageError unexpected) {
            // Another plugin's version may lack a method. Whether anything happened isn't known, so nothing is reported.
            this.logger.log(Level.WARNING, "Staff action " + job.id() + " from the forum went wrong. It is tried again "
                    + "when the forum hands it out again.", unexpected);
        }
        return JobOutcome.LEFT;
    }

    private @NotNull JobOutcome carryOut(@NotNull Job job) {
        String action = job.type().substring(0, job.type().length() - JOB_SUFFIX.length());
        PunishmentSource source = this.registry.source();
        PunishmentActor actor = this.registry.punishmentActor();
        DeportationActor deportations = this.registry.deportationActor();
        boolean deportation = action.equals(DEPORTATION);
        PunishmentLabeller labeller = this.registry.labeller();
        // Without its labeller, a deportation would be compared by its mute's wording.
        if (!this.offered.get().contains(action) || source == null || actor == null
                || deportation && (deportations == null || labeller == null)) {
            return JobOutcome.LEFT;
        }
        ActionRequest request;
        try {
            request = ForumJson.actionRequest(job, source.id());
        } catch (ForumException unreadable) {
            // Most likely the forum is newer than this plugin. Another server may be newer, too.
            return JobOutcome.failed(String.valueOf(unreadable.getMessage()));
        }
        if (deportation != (request.type() == PunishmentType.DEPORTATION)) {
            return JobOutcome.failed("A " + job.type() + " job can't be about a " + request.type().name().toLowerCase(Locale.ROOT));
        }
        PunishmentAction attempt = new PunishmentAction(request, source, actor, labeller, deportations, this.clock);
        JobOutcome outcome = deportation ? new DeportationAction(request, attempt, deportations, this.clock, this.logger).carryOut()
                : attempt.carryOut();
        if (outcome instanceof JobOutcome.Answered answered) {
            log(request, answered.answer());
        }
        return outcome;
    }

    /** The only record on this server of who acted: neither LibertyBans nor Deportation can store a forum name. */
    private void log(@NotNull ActionRequest request, @NotNull ActionAnswer answer) {
        ActionAnswer.Refusal refusal = answer.refusal();
        this.logger.info(request.operatorName() + " asked on the forum to " + request.kind().name().toLowerCase(Locale.ROOT) + " "
                + request.type().name().toLowerCase(Locale.ROOT) + " " + request.id() + " of " + request.player() + ": "
                + answer.code().wireName() + (refusal == null ? "" : ", " + refusal.wireName()) + ".");
    }
}
