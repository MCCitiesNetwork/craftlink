package com.minecraftcitiesnetwork.craftlink.job;

import com.google.gson.JsonObject;
import com.minecraftcitiesnetwork.craftlink.FakeForumApi;
import com.minecraftcitiesnetwork.craftlink.Stopping;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import com.minecraftcitiesnetwork.craftlink.groups.GroupSource;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class JobDispatcherTest {

    private static final Instant DEADLINE = Instant.parse("2026-12-01T12:00:50Z");

    private final FakeForumApi forum = new FakeForumApi();

    @Test
    void aHandledJobIsCompleted() {
        JobDispatcher dispatcher = new JobDispatcher(this.forum, Map.of("linked", (job, deadline) -> { }));

        dispatcher.dispatch(job(12, "linked"), DEADLINE);

        Assertions.assertEquals(List.of(12L), this.forum.completed);
        Assertions.assertTrue(this.forum.failed.isEmpty());
    }

    @Test
    void theHandlerGetsTheJobsDeadline() {
        Instant[] seen = new Instant[1];
        JobDispatcher dispatcher = new JobDispatcher(this.forum, Map.of("linked", (job, deadline) -> seen[0] = deadline));

        dispatcher.dispatch(job(12, "linked"), DEADLINE);

        Assertions.assertEquals(DEADLINE, seen[0]);
    }

    @Test
    void aHandlerFailureIsReportedWithItsMessage() {
        JobDispatcher dispatcher = new JobDispatcher(this.forum, Map.of("linked", (job, deadline) -> {
            throw new IllegalStateException("no forum user");
        }));

        dispatcher.dispatch(job(12, "linked"), DEADLINE);

        Assertions.assertEquals(Map.of(12L, "no forum user"), this.forum.failed);
        Assertions.assertTrue(this.forum.completed.isEmpty());
    }

    @Test
    void aFailureWithoutAMessageIsReportedByItsType() {
        JobDispatcher dispatcher = new JobDispatcher(this.forum, Map.of("linked", (job, deadline) -> {
            throw new NullPointerException();
        }));

        dispatcher.dispatch(job(12, "linked"), DEADLINE);

        Assertions.assertEquals(Map.of(12L, "NullPointerException"), this.forum.failed);
    }

    @Test
    void stoppingIsNeitherCompletedNorFailed() {
        JobDispatcher dispatcher = new JobDispatcher(this.forum, Map.of("linked", (job, deadline) -> {
            throw Stopping.now();
        }));

        Assertions.assertThrows(CancellationException.class, () -> dispatcher.dispatch(job(12, "linked"), DEADLINE));

        Assertions.assertTrue(this.forum.completed.isEmpty());
        Assertions.assertTrue(this.forum.failed.isEmpty());
    }

    @Test
    void aConnectionFailureInAHandlerIsThrownAndUsesNoAttempt() {
        for (ForumException.Kind kind : List.of(ForumException.Kind.UNREACHABLE, ForumException.Kind.SERVER_ERROR,
                ForumException.Kind.KEY_REJECTED)) {
            JobDispatcher dispatcher = new JobDispatcher(this.forum, Map.of("resync", (job, deadline) -> {
                throw new ForumException(kind, kind.name());
            }));

            ForumException thrown = Assertions.assertThrows(ForumException.class,
                    () -> dispatcher.dispatch(job(12, "resync"), DEADLINE));

            Assertions.assertEquals(kind, thrown.kind());
        }
        Assertions.assertTrue(this.forum.failed.isEmpty(), "an outage is not the job's fault");
        Assertions.assertTrue(this.forum.completed.isEmpty());
    }

    @Test
    void aBadResponseInAHandlerFailsTheJob() {
        JobDispatcher dispatcher = new JobDispatcher(this.forum, Map.of("resync", (job, deadline) -> {
            throw new ForumException(ForumException.Kind.BAD_RESPONSE, "not linked");
        }));

        dispatcher.dispatch(job(12, "resync"), DEADLINE);

        Assertions.assertEquals(Map.of(12L, "not linked"), this.forum.failed);
    }

    @Test
    void aPermissionPluginOutageInAHandlerIsThrownAndUsesNoAttempt() {
        JobDispatcher dispatcher = new JobDispatcher(this.forum, Map.of("resync", (job, deadline) -> {
            throw new GroupSource.Unavailable("storage timed out", new IllegalStateException());
        }));

        Assertions.assertThrows(GroupSource.Unavailable.class, () -> dispatcher.dispatch(job(12, "resync"), DEADLINE));

        Assertions.assertTrue(this.forum.failed.isEmpty());
        Assertions.assertTrue(this.forum.completed.isEmpty());
    }

    @Test
    void anUnknownTypeIsFailedWithoutAHandler() {
        JobDispatcher dispatcher = new JobDispatcher(this.forum, Map.of());

        dispatcher.dispatch(job(13, "renamed"), DEADLINE);

        Assertions.assertEquals(Map.of(13L, "Unknown job type: renamed"), this.forum.failed);
    }

    private static @NotNull Job job(long id, @NotNull String type) {
        return new Job(id, type, UUID.randomUUID(), "Notch", new JsonObject());
    }
}
