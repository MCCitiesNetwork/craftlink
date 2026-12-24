package com.minecraftcitiesnetwork.craftlink.libertybans;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiPredicate;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class BanScreenListenerTest {

    private static final UUID NOTCH = FakePunishment.NOTCH;
    private static final InetAddress ADDRESS = InetAddress.getLoopbackAddress();
    private static final Component BANNED = Component.text("You are banned.", NamedTextColor.RED);

    private final List<String> ownBanAsked = new ArrayList<>();
    private final BiPredicate<UUID, InetAddress> ownBan = (player, address) -> this.ownBanAsked.add(player + " " + address);

    /** With a code, or for a linked player. */
    @ParameterizedTest
    @ValueSource(strings = {"enter the code KXWT-4H7R", "log in"})
    void theLinesGoUnderLibertyBansOwnText(@NotNull String line) {
        BanScreenListener listener = new BanScreenListener((player, name, own) -> Optional.of(Component.text(line)), this.ownBan);

        Component shown = handle(listener);

        Assertions.assertEquals("You are banned.\n\n" + line, PlainTextComponentSerializer.plainText().serialize(shown));
        Assertions.assertEquals(BANNED, shown.children().getFirst(), "LibertyBans' text is kept as it was");
        Assertions.assertNull(shown.color(), "its colour doesn't spread to the new lines");
    }

    @Test
    void withNothingToAddTheTextIsUnchanged() {
        Assertions.assertSame(BANNED, handle(new BanScreenListener((player, name, own) -> Optional.empty(), this.ownBan)));
    }

    @Test
    void afterAnErrorTheTextIsUnchanged() {
        Assertions.assertSame(BANNED, handle(new BanScreenListener((player, name, own) -> {
            throw new IllegalStateException("bug");
        }, this.ownBan)));
        Assertions.assertSame(BANNED, handle(new BanScreenListener((player, name, own) -> {
            throw new NoClassDefFoundError("gone");
        }, this.ownBan)));
    }

    @Test
    void theirOwnBanIsLookedUpOnlyWhenAskedAndForThisLogin() {
        handle(new BanScreenListener((player, name, own) -> Optional.empty(), this.ownBan));
        Assertions.assertEquals(List.of(), this.ownBanAsked);

        handle(new BanScreenListener((player, name, own) -> {
            Assertions.assertEquals("Notch", name);
            Assertions.assertTrue(own.get());
            return Optional.empty();
        }, this.ownBan));
        Assertions.assertEquals(List.of(NOTCH + " " + ADDRESS), this.ownBanAsked);
    }

    private static @NotNull Component handle(@NotNull BanScreenListener listener) {
        return listener.handle(NOTCH, "Notch", ADDRESS, BANNED);
    }
}
