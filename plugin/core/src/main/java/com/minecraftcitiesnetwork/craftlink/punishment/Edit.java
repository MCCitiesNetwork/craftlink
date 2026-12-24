package com.minecraftcitiesnetwork.craftlink.punishment;

import org.jetbrains.annotations.Nullable;

/**
 * Values for the parts of a punishment that staff can change. A null part isn't changed.
 *
 * @param reason as staff typed it
 */
public record Edit(@Nullable String reason, @Nullable End end) {
}
