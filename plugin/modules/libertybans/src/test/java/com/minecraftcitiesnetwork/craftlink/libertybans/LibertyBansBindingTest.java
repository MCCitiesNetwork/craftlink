package com.minecraftcitiesnetwork.craftlink.libertybans;

import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentLabeller;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentRecord;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import space.arim.libertybans.api.AddressVictim;
import space.arim.libertybans.api.ConsoleOperator;
import space.arim.libertybans.api.LibertyBans;
import space.arim.libertybans.api.NetworkAddress;
import space.arim.libertybans.api.Operator;
import space.arim.libertybans.api.PlayerOperator;
import space.arim.libertybans.api.event.PostPardonEvent;
import space.arim.libertybans.api.event.PostPunishEvent;
import space.arim.libertybans.api.punish.Punishment;
import space.arim.omnibus.DefaultOmnibus;
import space.arim.omnibus.Omnibus;
import space.arim.omnibus.registry.RegistryPriorities;

class LibertyBansBindingTest {

    private static final UUID JEB = UUID.fromString("853c80ef-3c37-49fd-aa49-938b674adae6");
    private static final Instant NOW = FakePunishment.START.plusSeconds(3600);

    private final Omnibus omnibus = new DefaultOmnibus();
    private final List<PunishmentRecord> reported = new CopyOnWriteArrayList<>();

    private record Punished(@NotNull Punishment punishment) implements PostPunishEvent {

        @Override
        public @NotNull Punishment getPunishment() {
            return this.punishment;
        }
    }

    private record Pardoned(@NotNull Punishment punishment, @NotNull Operator operator) implements PostPardonEvent {

        @Override
        public @NotNull Punishment getPunishment() {
            return this.punishment;
        }

        @Override
        public @NotNull Operator getOperator() {
            return this.operator;
        }
    }

    private @NotNull Runnable listen() {
        return LibertyBansBinding.listen(this.omnibus.getEventBus(), Clock.fixed(NOW, ZoneOffset.UTC), this.reported::add);
    }

    private static @NotNull PunishmentRecord recordOf(@NotNull Punishment punishment) {
        return LibertyBansRecords.toRecord(punishment).orElseThrow();
    }

    @Test
    void aNewPunishmentIsReported() {
        listen();

        this.omnibus.getEventBus().fireAsyncEvent(new Punished(FakePunishment.ban(1))).join();

        Assertions.assertEquals(List.of(recordOf(FakePunishment.ban(1))), this.reported);
    }

    @Test
    void aPardonNamesTheStaffMemberWhoGaveIt() {
        listen();

        this.omnibus.getEventBus().fireAsyncEvent(new Pardoned(FakePunishment.ban(1), PlayerOperator.of(JEB))).join();

        Assertions.assertEquals(List.of(recordOf(FakePunishment.ban(1)).asLifted(NOW, JEB, null)), this.reported);
    }

    @Test
    void aPardonByTheConsoleSaysSo() {
        listen();

        this.omnibus.getEventBus().fireAsyncEvent(new Pardoned(FakePunishment.ban(1), ConsoleOperator.INSTANCE)).join();

        Assertions.assertEquals(List.of(recordOf(FakePunishment.ban(1)).asLifted(NOW, null, "Console")), this.reported);
    }

    @Test
    void aPunishmentOnAnAddressAloneIsNotReported() {
        FakePunishment onAddress = FakePunishment.ban(1).victim(
                AddressVictim.of(NetworkAddress.of(new byte[] {(byte) 203, 0, 113, 7})));
        listen();

        this.omnibus.getEventBus().fireAsyncEvent(new Punished(onAddress)).join();
        this.omnibus.getEventBus().fireAsyncEvent(new Pardoned(onAddress, ConsoleOperator.INSTANCE)).join();

        Assertions.assertEquals(List.of(), this.reported);
    }

    @Test
    void nothingIsReportedOnceItHasStoppedListening() {
        listen().run();

        this.omnibus.getEventBus().fireAsyncEvent(new Punished(FakePunishment.ban(1))).join();
        this.omnibus.getEventBus().fireAsyncEvent(new Pardoned(FakePunishment.ban(1), ConsoleOperator.INSTANCE)).join();

        Assertions.assertEquals(List.of(), this.reported);
    }

    @Test
    void theSourceIsThereFromConnectingToDisconnecting() {
        this.omnibus.getRegistry().register(LibertyBans.class, RegistryPriorities.LOWEST, new FakeLibertyBans().api, "test");
        PunishmentRegistry registry = registryMissingItsSource();

        Runnable disconnect = LibertyBansBinding.connect(registry, this.omnibus);
        Assertions.assertFalse(registry.labellerWithoutSource());
        Assertions.assertEquals(Set.of("punishment"), registry.actions());

        disconnect.run();
        Assertions.assertEquals(Set.of(), registry.actions());
        Assertions.assertTrue(registry.labellerWithoutSource());
    }

    @Test
    void withoutLibertyBansConnectingFailsAndAddsNothing() {
        PunishmentRegistry registry = registryMissingItsSource();

        Assertions.assertThrows(IllegalStateException.class, () -> LibertyBansBinding.connect(registry, this.omnibus));
        Assertions.assertTrue(registry.labellerWithoutSource());
    }

    /** With a labeller, the registry says whether it has a source. */
    private static @NotNull PunishmentRegistry registryMissingItsSource() {
        PunishmentRegistry registry = new PunishmentRegistry();
        registry.labeller(new PunishmentLabeller() {
            @Override
            public boolean hasOne(@NotNull UUID player) {
                return false;
            }

            @Override
            public @NotNull String label() {
                return "test";
            }

            @Override
            public @NotNull PunishmentRecord label(@NotNull PunishmentRecord record, boolean active) {
                return record;
            }
        });
        Assertions.assertTrue(registry.labellerWithoutSource());
        return registry;
    }
}
