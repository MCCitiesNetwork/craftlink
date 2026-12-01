package com.minecraftcitiesnetwork.craftlink.paper.job;

import com.google.gson.JsonElement;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import org.jetbrains.annotations.NotNull;

/** The forum account a linked or unlinked job is about, read from its payload. */
public record ForumUser(int id, @NotNull String username) {

    /** @throws IllegalArgumentException when the payload lacks the forum account */
    public static @NotNull ForumUser from(@NotNull Job job) {
        JsonElement id = job.payload().get("forum_user_id");
        JsonElement username = job.payload().get("forum_username");
        if (id == null || !id.isJsonPrimitive() || !id.getAsJsonPrimitive().isNumber()
                || username == null || !username.isJsonPrimitive() || !username.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("Job " + job.id() + " has no forum account");
        }
        return new ForumUser(id.getAsInt(), username.getAsString());
    }
}
