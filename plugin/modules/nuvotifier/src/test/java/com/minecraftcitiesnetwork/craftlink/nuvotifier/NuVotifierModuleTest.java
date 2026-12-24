package com.minecraftcitiesnetwork.craftlink.nuvotifier;

import com.minecraftcitiesnetwork.craftlink.vote.VoteQueue;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NuVotifierModuleTest {

    @TempDir
    Path folder;

    private final List<String> logged = new ArrayList<>();
    private final Logger logger = Logger.getAnonymousLogger();

    NuVotifierModuleTest() {
        this.logger.setUseParentHandlers(false);
        this.logger.setFilter(record -> this.logged.add(record.getMessage()));
    }

    @Test
    void withoutVotifierAndVotesThereIsNothingToDo() {
        Assertions.assertNull(NuVotifierModule.openQueue(false, file(), this.logger));

        Assertions.assertEquals(1, this.logged.size());
        Assertions.assertFalse(Files.exists(file()));
    }

    @Test
    void votesLeftFromBeforeAreSentWithoutVotifierToo() throws IOException {
        Files.writeString(file(), "{\"votes\": []}");

        close(NuVotifierModule.openQueue(false, file(), this.logger));

        Assertions.assertEquals(1, this.logged.size());
    }

    @Test
    void withVotifierTheQueueIsAlwaysOpened() {
        close(NuVotifierModule.openQueue(true, file(), this.logger));

        Assertions.assertEquals(List.of(), this.logged);
    }

    private static void close(VoteQueue queue) {
        Assertions.assertNotNull(queue);
        queue.close();
    }

    private @NotNull Path file() {
        return this.folder.resolve("votes.json");
    }
}
