package com.minecraftcitiesnetwork.craftlink.paper.job;

import com.google.gson.JsonObject;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class ResyncJobHandlerTest {

    private static final UUID PLAYER = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");

    @Test
    void aResyncJobReportsThatPlayer() {
        List<UUID> resynced = new ArrayList<>();
        ResyncJobHandler handler = new ResyncJobHandler(player -> {
            resynced.add(player);
            return CompletableFuture.completedFuture(null);
        });

        handler.handle(new Job(14, "resync", PLAYER, "Notch", new JsonObject())).join();

        Assertions.assertEquals(List.of(PLAYER), resynced);
    }

    @Test
    void aFailedReportFailsTheJob() {
        ResyncJobHandler handler = new ResyncJobHandler(
                player -> CompletableFuture.failedFuture(new IllegalStateException("LuckPerms has no player")));

        Assertions.assertThrows(CompletionException.class,
                () -> handler.handle(new Job(14, "resync", PLAYER, "Notch", new JsonObject())).join());
    }
}
