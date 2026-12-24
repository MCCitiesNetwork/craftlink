package com.minecraftcitiesnetwork.craftlink.nuvotifier;

import com.minecraftcitiesnetwork.craftlink.vote.VoteQueue;
import com.vexsoftware.votifier.model.Vote;
import com.vexsoftware.votifier.model.VotifierEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** With NuVotifier's real classes. */
class VotifierBindingTest {

    private static final String ADDRESS = "203.0.113.9";

    private final List<String> received = new ArrayList<>();
    private final VotifierBinding.VoteListener listener =
            new VotifierBinding.VoteListener((name, site) -> this.received.add(name + " on " + site));

    @Test
    void aVotesNameAndSiteArePassedOn() {
        this.listener.onVote(new VotifierEvent(vote("PlanetMinecraft.com", "Notch")));

        Assertions.assertEquals(List.of("Notch on PlanetMinecraft.com"), this.received);
    }

    @Test
    void aVoteWithoutANameOrSiteIsPassedOnForTheListToRefuse() {
        this.listener.onVote(new VotifierEvent(new Vote(null, null, null, (String) null)));

        Assertions.assertEquals(List.of("null on null"), this.received);
    }

    @Test
    void theVotersAddressIsNeitherSavedNorLogged(@TempDir Path folder) throws IOException {
        List<String> logged = new ArrayList<>();
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.setLevel(Level.ALL);
        logger.setFilter(record -> logged.add(record.getMessage()));
        Path file = folder.resolve("votes.json");
        VoteQueue queue = VoteQueue.open(file, Clock.systemUTC(), logger);

        new VotifierBinding.VoteListener(queue::add).onVote(new VotifierEvent(vote("PlanetMinecraft.com", "Notch")));
        queue.close();

        String saved = Files.readString(file);
        Assertions.assertTrue(saved.contains("Notch") && saved.contains("PlanetMinecraft.com"), saved);
        Assertions.assertFalse(saved.contains(ADDRESS), saved);
        Assertions.assertEquals(List.of(), logged);
    }

    private static @NotNull Vote vote(@NotNull String site, @NotNull String name) {
        return new Vote(site, name, ADDRESS, "1798162345");
    }
}
