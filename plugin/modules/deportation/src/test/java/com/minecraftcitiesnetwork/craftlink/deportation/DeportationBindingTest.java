package com.minecraftcitiesnetwork.craftlink.deportation;

import com.minecraftcitiesnetwork.craftlink.punishment.DeportationActor;
import com.minecraftcitiesnetwork.craftlink.punishment.DeportationAnswer;
import java.util.Set;
import java.util.logging.Logger;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class DeportationBindingTest {

    private static final Logger LOGGER = Logger.getLogger("test");

    @Test
    void anOlderDeportationOnlyLosesTheActions() {
        Assertions.assertNull(DeportationBinding.actor(() -> {
            throw new NoClassDefFoundError("com/minecraftcitiesnetwork/deportation/api/DeportationActions");
        }, LOGGER));
    }

    @Test
    void aDeportationThatOffersNoActionsOnlyLosesThem() {
        Assertions.assertNull(DeportationBinding.actor(() -> null, LOGGER));
    }

    @Test
    void aNewerDeportationKeepsItsActions() {
        DeportationActor actor = request -> new DeportationAnswer(DeportationAnswer.Outcome.FAILED, Set.of());

        Assertions.assertSame(actor, DeportationBinding.actor(() -> actor, LOGGER));
    }
}
