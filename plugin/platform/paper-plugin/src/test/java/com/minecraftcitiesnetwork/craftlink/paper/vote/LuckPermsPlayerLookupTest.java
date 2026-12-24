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
    private static final UUID SOMEBODY = UUID.fromString("853c80ef-3c37-49fd-aa49-938b674adae6");

    // What the server knows about the typed name.
    private @Nullable PlayerLookup.Found onServer;

    @Test
    void aKnownPlayerHasTheirOwnCapitals() {
        this.onServer = new PlayerLookup.Found(NOTCH, "Notch");

        Assertions.assertEquals(Optional.of(new PlayerLookup.Found(NOTCH, "Notch")), lookup(done(NOTCH), done("notch")).find("nOTCH"));
    }

    @Test
    void withoutThemTheTypedNameIsKept() {
        Assertions.assertEquals(Optional.of(new PlayerLookup.Found(NOTCH, "nOTCH")), lookup(done(NOTCH), done("notch")).find("nOTCH"));
    }

    @Test
    void aNameThatChangedHandsBelongsToWhoeverTheDatabaseSays() {
        this.onServer = new PlayerLookup.Found(SOMEBODY, "Notch");

        Assertions.assertEquals(Optional.of(new PlayerLookup.Found(NOTCH, "nOTCH")), lookup(done(NOTCH), done("notch")).find("nOTCH"));
    }

    @Test
    void aNameTheDatabaseDoesNotKnowIsNobody() {
        Assertions.assertEquals(Optional.empty(), lookup(done(null), done("notch")).find("Notch"));
    }

    /** LuckPerms saves a player whose name it doesn't know as "null", and gives any of them for that name. */
    @Test
    void theNameNullIsNotAPlayerWithoutAName() {
        Assertions.assertEquals(Optional.empty(), lookup(done(SOMEBODY), done(null)).find("null"));
        Assertions.assertEquals(Optional.empty(), lookup(done(SOMEBODY), done("jeb_")).find("Notch"));
    }

    @Test
    void aPlayerReallyCalledNullIsFoundOnTheServer() {
        this.onServer = new PlayerLookup.Found(NOTCH, "Null");

        // Whichever of the players saved as "null" the database gives.
        Assertions.assertEquals(Optional.of(this.onServer), lookup(done(SOMEBODY), done(null)).find("null"));
        Assertions.assertEquals(Optional.of(this.onServer), lookup(done(NOTCH), done(null)).find("null"));
    }

    @Test
    void aSlowOrBrokenDatabaseIsAnOutage() {
        PlayerLookup slow = lookup(new CompletableFuture<>(), done("notch"));
        PlayerLookup slowName = lookup(done(NOTCH), new CompletableFuture<>());
        PlayerLookup broken = lookup(CompletableFuture.failedFuture(new IllegalStateException("No connection")), done("notch"));

        Assertions.assertThrows(PlayerLookup.Unavailable.class, () -> slow.find("Notch"));
        Assertions.assertThrows(PlayerLookup.Unavailable.class, () -> slowName.find("Notch"));
        String message = Assertions.assertThrows(PlayerLookup.Unavailable.class, () -> broken.find("Notch")).getMessage();
        Assertions.assertTrue(message.contains("No connection"), message);
    }

    @Test
    void stoppingEndsTheWaitAndKeepsTheInterrupt() {
        Thread.currentThread().interrupt();

        Assertions.assertThrows(CancellationException.class, () -> lookup(new CompletableFuture<>(), done("notch")).find("Notch"));
        Assertions.assertTrue(Thread.interrupted());
    }

    private static <T> @NotNull CompletableFuture<T> done(@Nullable T answer) {
        return CompletableFuture.completedFuture(answer);
    }

    private @NotNull PlayerLookup lookup(@NotNull CompletableFuture<@Nullable UUID> player, @NotNull CompletableFuture<@Nullable String> name) {
        return new LuckPermsPlayerLookup(typed -> player, id -> name, typed -> Optional.ofNullable(this.onServer), Duration.ofMillis(50));
    }
}
