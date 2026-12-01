package com.minecraftcitiesnetwork.craftlink.link;

import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.ForumFailures;
import com.minecraftcitiesnetwork.craftlink.forum.LinkCodeOutcome;
import com.minecraftcitiesnetwork.craftlink.poll.ConnectionStatus;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import org.jetbrains.annotations.NotNull;

/** Asks the forum for a link code when a player types /link. */
public final class LinkService {

    private final ForumApi forum;
    private final Supplier<ConnectionStatus.State> state;

    public LinkService(@NotNull ForumApi forum, @NotNull Supplier<ConnectionStatus.State> state) {
        this.forum = forum;
        this.state = state;
    }

    /** Never fails: every outcome, including errors, is a {@link LinkResult}. */
    public @NotNull CompletableFuture<LinkResult> requestLink(@NotNull UUID player, @NotNull String name) {
        ConnectionStatus.State current = this.state.get();
        if (current == ConnectionStatus.State.KEY_REJECTED || current == ConnectionStatus.State.VERSION_MISMATCH) {
            return CompletableFuture.completedFuture(new LinkResult.Unavailable());
        }
        // NOT_CONNECTED still asks: the forum may be back before the next poll notices.
        return this.forum.requestLinkCode(player, name).handle((outcome, ex) -> {
            if (ex != null) {
                ForumException.Kind kind = ForumFailures.unwrap(ex).kind();
                return kind == ForumException.Kind.UNREACHABLE || kind == ForumException.Kind.SERVER_ERROR
                        ? new LinkResult.Unreachable()
                        : new LinkResult.Unavailable();
            }
            return switch (outcome) {
                case LinkCodeOutcome.Issued issued -> new LinkResult.Issued(issued.code().url());
                case LinkCodeOutcome.AlreadyLinked linked -> new LinkResult.AlreadyLinked(linked.forumUsername());
            };
        });
    }
}
