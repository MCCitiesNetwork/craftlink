package com.minecraftcitiesnetwork.craftlink.job;

import com.google.gson.JsonObject;
import com.minecraftcitiesnetwork.craftlink.FakeForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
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
            throw new InterruptedException();
        }));

        Assertions.assertThrows(CancellationException.class, () -> dispatcher.dispatch(job(12, "linked"), DEADLINE));

        Assertions.assertTrue(Thread.interrupted(), "the interrupt is kept for the caller");
        Assertions.assertTrue(this.forum.completed.isEmpty());
        Assertions.assertTrue(this.forum.failed.isEmpty());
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
