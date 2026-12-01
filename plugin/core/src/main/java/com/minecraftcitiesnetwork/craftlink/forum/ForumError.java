package com.minecraftcitiesnetwork.craftlink.forum;

import java.util.Map;
import org.jetbrains.annotations.NotNull;

/** The first error in a XenForo API error reply. */
public record ForumError(@NotNull String code, @NotNull String message, @NotNull Map<String, String> params) {

    public ForumError {
        params = Map.copyOf(params);
    }
}
