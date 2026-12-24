package com.minecraftcitiesnetwork.craftlink.paper.config;

import com.minecraftcitiesnetwork.craftlink.forum.ForumConnection;
import org.jetbrains.annotations.NotNull;
import org.spongepowered.configurate.objectmapping.ConfigSerializable;
import org.spongepowered.configurate.objectmapping.meta.Required;
import org.spongepowered.configurate.objectmapping.meta.Setting;

/** config.yml. */
@ConfigSerializable
public record CraftLinkSettings(
        @Setting("forum-url") @Required @NotNull String forumUrl,
        @Setting("api-key") @Required @NotNull String apiKey,
        @Setting("poll-interval-seconds") long pollIntervalSeconds,
        @Setting("on-link") @Required @NotNull OnLinkSettings onLink,
        @Setting("link-request-limit") int linkRequestLimit,
        @Setting("refuse-forum-actions") boolean refuseForumActions) {

    private static final long DEFAULT_POLL_SECONDS = 10;
    private static final long MIN_POLL_SECONDS = 2;
    private static final int DEFAULT_LINK_REQUEST_LIMIT = 8;

    public CraftLinkSettings {
        // An absent primitive key arrives as 0, so 0 means "use the default".
        pollIntervalSeconds = pollIntervalSeconds <= 0 ? DEFAULT_POLL_SECONDS : Math.max(MIN_POLL_SECONDS, pollIntervalSeconds);
        linkRequestLimit = linkRequestLimit <= 0 ? DEFAULT_LINK_REQUEST_LIMIT : linkRequestLimit;
        while (forumUrl.endsWith("/")) {
            forumUrl = forumUrl.substring(0, forumUrl.length() - 1);
        }
    }

    public @NotNull ForumConnection connection() {
        return new ForumConnection(this.forumUrl, this.apiKey);
    }
}
