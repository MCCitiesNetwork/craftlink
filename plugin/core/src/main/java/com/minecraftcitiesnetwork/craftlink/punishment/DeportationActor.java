package com.minecraftcitiesnetwork.craftlink.punishment;

import org.jetbrains.annotations.NotNull;

/** What a module can do to deportations. Called on the CraftLink thread. */
public interface DeportationActor {

    /** Carries out a valid request, waiting at most 15 seconds. */
    @NotNull DeportationAnswer act(@NotNull ActionRequest request);
}
