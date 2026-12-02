package com.minecraftcitiesnetwork.craftlink.link;

import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.LinkCodeOutcome;
import com.minecraftcitiesnetwork.craftlink.poll.ConnectionStatus;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Supplier;
import org.jetbrains.annotations.NotNull;

/**
 * Asks the forum for a link code when a player types /link. The request runs on its own executor,
 * not the poll thread, so a player never waits behind a sync cycle.
 */
public final class LinkService {

    private final ForumApi forum;
    private final Supplier<ConnectionStatus.State> state;
    private final Executor requests;

    public LinkService(@NotNull ForumApi forum, @NotNull Supplier<ConnectionStatus.State> state,
                       @NotNull Executor requests) {
        this.forum = forum;
        this.state = state;
        this.requests = requests;
    }

    /** Never fails: every outcome, including errors, is a {@link LinkResult}. */
    public @NotNull CompletableFuture<LinkResult> requestLink(@NotNull UUID player, @NotNull String name) {
        ConnectionStatus.State current = this.state.get();
        if (current == ConnectionStatus.State.KEY_REJECTED || current == ConnectionStatus.State.VERSION_MISMATCH) {
            return CompletableFuture.completedFuture(new LinkResult.Unavailable());
        }
        // NOT_CONNECTED still asks: the forum may be back before the next poll notices.
        return CompletableFuture.supplyAsync(() -> request(player, name), this.requests);
    }

    private @NotNull LinkResult request(@NotNull UUID player, @NotNull String name) {
        try {
            return switch (this.forum.requestLinkCode(player, name)) {
                case LinkCodeOutcome.Issued issued -> new LinkResult.Issued(issued.url());
                case LinkCodeOutcome.AlreadyLinked linked -> new LinkResult.AlreadyLinked(linked.forumUsername());
            };
        } catch (ForumException failure) {
            return failure.kind() == ForumException.Kind.UNREACHABLE || failure.kind() == ForumException.Kind.SERVER_ERROR
                    ? new LinkResult.Unreachable()
                    : new LinkResult.Unavailable();
        }
    }
}
