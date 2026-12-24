package com.minecraftcitiesnetwork.craftlink.punishment;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.jetbrains.annotations.NotNull;

/** Answers as a test tells it to. */
final class FakeDeportationActor implements DeportationActor {

    final List<ActionRequest> requests = new ArrayList<>();
    final Set<UUID> deported = new HashSet<>();
    /** Gives each answer; may throw, or change the punishments first. */
    Supplier<DeportationAnswer> answer = () -> answer(DeportationAnswer.Outcome.DONE);
    /** Runs before each look at who is deported; may throw. */
    Runnable beforeRead = () -> { };

    static @NotNull DeportationAnswer answer(DeportationAnswer.@NotNull Outcome outcome, ActionAnswer.@NotNull Warning... warnings) {
        return new DeportationAnswer(outcome, Set.of(warnings));
    }

    @Override
    public @NotNull DeportationAnswer act(@NotNull ActionRequest request) {
        this.requests.add(request);
        return this.answer.get();
    }

    @Override
    public boolean deported(@NotNull UUID player) {
        this.beforeRead.run();
        return this.deported.contains(player);
    }
}
