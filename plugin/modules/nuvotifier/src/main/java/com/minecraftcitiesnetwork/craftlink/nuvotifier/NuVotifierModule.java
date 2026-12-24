package com.minecraftcitiesnetwork.craftlink.nuvotifier;

import com.minecraftcitiesnetwork.craftlink.paper.CraftLinkPlugin;
import com.minecraftcitiesnetwork.craftlink.vote.VoteQueue;
import com.minecraftcitiesnetwork.pluginInfrastructure.modules.SimplePluginModule;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.event.Listener;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Passes the votes that Votifier receives to CraftLink. Without Votifier it only sends the votes left from before, if any. */
public final class NuVotifierModule extends SimplePluginModule<CraftLinkPlugin> {

    // Null while there is nothing to do.
    private @Nullable VoteQueue queue;

    public NuVotifierModule() {
    }

    @Override
    public void initialize(@NotNull CraftLinkPlugin plugin, @NotNull Path dataFolder) {
        super.initialize(plugin, dataFolder);
        boolean votifier = plugin.getServer().getPluginManager().isPluginEnabled("Votifier");
        VoteQueue votes = openQueue(votifier, dataFolder.resolve("votes.json"), plugin.getLogger());
        if (votes == null) {
            return;
        }
        this.queue = votes;
        plugin.votes().queue(votes);
        if (!votifier) {
            return;
        }
        try {
            Listener listener = VotifierBinding.listener(votes::add);
            registerListener(listener);
            VotifierBinding.requireRegistered(listener);
        } catch (LinkageError error) {
            // Votes from before are still sent.
            plugin.getLogger().log(Level.SEVERE, "Votifier is running, but CraftLink can't use this version of it, "
                    + "so new votes aren't counted.", error);
        }
    }

    /** The waiting votes, or null, with a line in the log, when there can't be any. */
    static @Nullable VoteQueue openQueue(boolean votifier, @NotNull Path file, @NotNull Logger logger) {
        if (!votifier && Files.notExists(file)) {
            logger.info("Votifier isn't running, so its module has nothing to do.");
            return null;
        }
        if (!votifier) {
            logger.info("Votifier isn't running, so no new votes are counted. Votes left from before are still sent.");
        }
        return VoteQueue.open(file, Clock.systemUTC(), logger);
    }

    @Override
    public void shutdown(@NotNull CraftLinkPlugin plugin) {
        unregisterListeners();
        VoteQueue open = this.queue;
        if (open != null) {
            this.queue = null;
            plugin.votes().queue(null);
            // Waits a moment for the last votes to be saved. The server is stopping, so nothing else is held up.
            open.close();
        }
        super.shutdown(plugin);
    }
}
