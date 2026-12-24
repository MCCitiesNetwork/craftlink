package com.minecraftcitiesnetwork.craftlink.nuvotifier;

import com.minecraftcitiesnetwork.craftlink.paper.CraftLinkPlugin;
import com.minecraftcitiesnetwork.craftlink.vote.VoteQueue;
import com.minecraftcitiesnetwork.pluginInfrastructure.modules.SimplePluginModule;
import java.nio.file.Path;
import java.time.Clock;
import java.util.logging.Level;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Passes the votes that Votifier receives to CraftLink. Does nothing on a server without Votifier. */
public final class NuVotifierModule extends SimplePluginModule<CraftLinkPlugin> {

    // Null while not connected to Votifier.
    private @Nullable VoteQueue queue;

    public NuVotifierModule() {
    }

    @Override
    public void initialize(@NotNull CraftLinkPlugin plugin, @NotNull Path dataFolder) {
        super.initialize(plugin, dataFolder);
        if (!plugin.getServer().getPluginManager().isPluginEnabled("Votifier")) {
            plugin.getLogger().info("Votifier isn't running, so its module has nothing to do.");
            return;
        }
        VoteQueue votes = VoteQueue.open(dataFolder.resolve("votes.json"), Clock.systemUTC(), plugin.getLogger());
        try {
            registerListener(VotifierBinding.listener(votes::add));
            plugin.votes().queue(votes);
            this.queue = votes;
        } catch (LinkageError error) {
            votes.close();
            plugin.getLogger().log(Level.SEVERE, "Votifier is running, but CraftLink can't use this version of it, "
                    + "so votes aren't counted.", error);
        }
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
