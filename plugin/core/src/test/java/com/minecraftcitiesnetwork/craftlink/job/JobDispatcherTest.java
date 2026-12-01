package com.minecraftcitiesnetwork.craftlink.job;

import com.google.gson.JsonObject;
import com.minecraftcitiesnetwork.craftlink.FakeForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class JobDispatcherTest {

    private final FakeForumApi forum = new FakeForumApi();

    @Test
    void aHandledJobIsCompleted() {
        JobDispatcher dispatcher = new JobDispatcher(this.forum,
                Map.of("linked", job -> CompletableFuture.completedFuture(null)));

        dispatcher.dispatch(job(12, "linked")).join();

        Assertions.assertEquals(List.of(12L), this.forum.completed);
        Assertions.assertTrue(this.forum.failed.isEmpty());
    }

    @Test
    void aHandlerFailureIsReportedWithItsMessage() {
        JobDispatcher dispatcher = new JobDispatcher(this.forum,
                Map.of("linked", job -> CompletableFuture.failedFuture(new IllegalStateException("no forum user"))));

        dispatcher.dispatch(job(12, "linked")).join();

        Assertions.assertEquals(Map.of(12L, "no forum user"), this.forum.failed);
        Assertions.assertTrue(this.forum.completed.isEmpty());
    }

    @Test
    void aHandlerThatThrowsIsReportedToo() {
        JobDispatcher dispatcher = new JobDispatcher(this.forum, Map.of("linked", job -> {
            throw new IllegalArgumentException("bad payload");
        }));

        dispatcher.dispatch(job(12, "linked")).join();

        Assertions.assertEquals(Map.of(12L, "bad payload"), this.forum.failed);
    }

    @Test
    void aFailureWithoutAMessageIsReportedByItsType() {
        JobDispatcher dispatcher = new JobDispatcher(this.forum,
                Map.of("linked", job -> CompletableFuture.failedFuture(new NullPointerException())));

        dispatcher.dispatch(job(12, "linked")).join();

        Assertions.assertEquals(Map.of(12L, "NullPointerException"), this.forum.failed);
    }

    @Test
    void anUnknownTypeIsFailedWithoutAHandler() {
        JobDispatcher dispatcher = new JobDispatcher(this.forum, Map.of());

        dispatcher.dispatch(job(13, "renamed")).join();

        Assertions.assertEquals(Map.of(13L, "Unknown job type: renamed"), this.forum.failed);
    }

    private static @NotNull Job job(long id, @NotNull String type) {
        return new Job(id, type, UUID.randomUUID(), "Notch", new JsonObject());
    }
}
