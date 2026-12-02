package com.minecraftcitiesnetwork.craftlink;

import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class StoppingTest {

    @Test
    void aTaskRunsOnTheExecutor() throws Exception {
        Assertions.assertEquals("done", Stopping.supplyAsync(Runnable::run, () -> "done").get(5, TimeUnit.SECONDS));
    }

    @Test
    void aRefusedTaskGivesAStopInsteadOfThrowing() {
        ExecutorService stopped = Executors.newSingleThreadExecutor();
        stopped.shutdown();

        CompletableFuture<String> result = Stopping.supplyAsync(stopped, () -> "never");

        // A future failed with a CancellationException counts as cancelled: that is what a stop is.
        Assertions.assertTrue(result.isCancelled());
        Throwable stop = result.handle((value, ex) -> ex).join();
        Assertions.assertInstanceOf(CancellationException.class, stop);
        Assertions.assertInstanceOf(RejectedExecutionException.class, stop.getCause());
    }
}
