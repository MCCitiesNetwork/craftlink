package com.minecraftcitiesnetwork.craftlink.punishment;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class PunishmentRegistryTest {

    private static final Instant NOW = FakePunishmentSource.NOW;
    private static final UUID PLAYER = UUID.randomUUID();
    private static final UUID STAFF = UUID.randomUUID();

    private final PunishmentRegistry registry = new PunishmentRegistry();

    @Test
    void aLaterReportOfTheSamePunishmentReplacesTheEarlier() {
        PunishmentRecord lifted = FakePunishmentSource.ban(1).asLifted(NOW, STAFF, null);
        this.registry.changed(FakePunishmentSource.ban(1));
        this.registry.changed(FakePunishmentSource.ban(2));
        this.registry.changed(lifted);

        Assertions.assertEquals(List.of(lifted, FakePunishmentSource.ban(2)), this.registry.takeChanged());
    }

    @Test
    void eventsAreTakenOnceInTheOrderTheyHappened() {
        this.registry.released(PLAYER, STAFF, NOW, "Alt", null);
        this.registry.deported(PLAYER);
        this.registry.changed(FakePunishmentSource.ban(1));

        Assertions.assertEquals(List.of(new PunishmentRegistry.Released(PLAYER, STAFF, NOW, "Alt", null), new PunishmentRegistry.Deported(PLAYER)),
                this.registry.takeDeportationEvents());
        Assertions.assertEquals(1, this.registry.takeChanged().size());
        Assertions.assertEquals(List.of(), this.registry.takeDeportationEvents());
        Assertions.assertEquals(List.of(), this.registry.takeChanged());
    }

    @Test
    void aLabellerNeedsASource() {
        Assertions.assertFalse(this.registry.labellerWithoutSource());
        this.registry.labeller(new FakeLabeller());
        Assertions.assertTrue(this.registry.labellerWithoutSource());
        this.registry.source(new FakePunishmentSource());
        Assertions.assertFalse(this.registry.labellerWithoutSource());
        this.registry.source(null);
        Assertions.assertTrue(this.registry.labellerWithoutSource());
    }
}
