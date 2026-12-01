package com.minecraftcitiesnetwork.craftlink.forum;

import org.jetbrains.annotations.NotNull;

/** The forum account a linked or unlinked job is about. Read with {@link ForumJson#forumUser}. */
public record ForumUser(int id, @NotNull String username) {
}
