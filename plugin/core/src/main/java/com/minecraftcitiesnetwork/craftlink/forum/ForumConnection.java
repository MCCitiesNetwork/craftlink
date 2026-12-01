package com.minecraftcitiesnetwork.craftlink.forum;

import org.jetbrains.annotations.NotNull;

/** Where the forum is and the API key this server uses. The URL has no trailing slash. */
public record ForumConnection(@NotNull String baseUrl, @NotNull String apiKey) {
}
