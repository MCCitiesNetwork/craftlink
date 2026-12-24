package com.minecraftcitiesnetwork.craftlink.paper.vote;

import com.minecraftcitiesnetwork.craftlink.vote.PlayerLookup;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class LuckPermsPlayerLookupTest {

    private static final UUID NOTCH = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");

    @Test
    void aKnownPlayerHasTheirOwnCapitals() {
        Assertions.assertEquals(Optional.of(new PlayerLookup.Found(NOTCH, "Notch")),
                lookup(CompletableFuture.completedFuture(NOTCH), "Notch").find("nOTCH"));
    }

    @Test
    void withoutThemTheTypedNameIsKept() {
        Assertions.assertEquals(Optional.of(new PlayerLookup.Found(NOTCH, "nOTCH")),
                lookup(CompletableFuture.completedFuture(NOTCH), null).find("nOTCH"));
    }

    @Test
    void aNameTheDatabaseDoesNotKnowIsNobody() {
        Assertions.assertEquals(Optional.empty(), lookup(CompletableFuture.completedFuture(null), "Notch").find("Notch"));
    }

    @Test
    void aSlowOrBrokenDatabaseIsAnOutage() {
        PlayerLookup slow = lookup(new CompletableFuture<>(), null);
        PlayerLookup broken = lookup(CompletableFuture.failedFuture(new IllegalStateException("No connection")), null);

        Assertions.assertThrows(PlayerLookup.Unavailable.class, () -> slow.find("Notch"));
        String message = Assertions.assertThrows(PlayerLookup.Unavailable.class, () -> broken.find("Notch")).getMessage();
        Assertions.assertTrue(message.contains("No connection"), message);
    }

    @Test
    void stoppingEndsTheWaitAndKeepsTheInterrupt() {
        Thread.currentThread().interrupt();

        Assertions.assertThrows(CancellationException.class, () -> lookup(new CompletableFuture<>(), null).find("Notch"));
        Assertions.assertTrue(Thread.interrupted());
    }

    private static @NotNull PlayerLookup lookup(@NotNull CompletableFuture<@Nullable UUID> answer, @Nullable String ownName) {
        return new LuckPermsPlayerLookup(name -> answer, (player, typed) -> Optional.ofNullable(ownName), Duration.ofMillis(50));
    }
}
