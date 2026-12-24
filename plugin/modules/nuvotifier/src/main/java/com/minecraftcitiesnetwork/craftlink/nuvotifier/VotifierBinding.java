package com.minecraftcitiesnetwork.craftlink.nuvotifier;

import com.vexsoftware.votifier.model.Vote;
import com.vexsoftware.votifier.model.VotifierEvent;
import java.util.function.BiConsumer;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.plugin.RegisteredListener;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Connects CraftLink to Votifier. The only class that names Votifier's types, so that the entry class loads without it. */
final class VotifierBinding {

    private VotifierBinding() {
    }

    /** @param received takes the name the voter typed and the vote site's name; called on the main thread */
    static @NotNull Listener listener(@NotNull BiConsumer<@Nullable String, @Nullable String> received) {
        return new VoteListener(received);
    }

    /**
     * Paper catches the error when a listener's event can't be loaded, logs it, and registers nothing.
     *
     * @throws LinkageError when that happened to this listener
     */
    static void requireRegistered(@NotNull Listener listener) {
        for (RegisteredListener registered : VotifierEvent.getHandlerList().getRegisteredListeners()) {
            if (registered.getListener() == listener) {
                return;
            }
        }
        throw new NoClassDefFoundError("The server could not register a listener for Votifier's votes. See its error above.");
    }

    static final class VoteListener implements Listener {

        private final BiConsumer<@Nullable String, @Nullable String> received;

        VoteListener(@NotNull BiConsumer<@Nullable String, @Nullable String> received) {
            this.received = received;
        }

        /** Takes only these two. The vote also holds the voter's address, which CraftLink must not keep or log. */
        @EventHandler
        public void onVote(@NotNull VotifierEvent event) {
            Vote vote = event.getVote();
            this.received.accept(vote.getUsername(), vote.getServiceName());
        }
    }
}
