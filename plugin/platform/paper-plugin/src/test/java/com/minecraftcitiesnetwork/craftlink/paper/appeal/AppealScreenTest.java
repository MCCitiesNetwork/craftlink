package com.minecraftcitiesnetwork.craftlink.paper.appeal;

import com.minecraftcitiesnetwork.craftlink.forum.AppealCode;
import com.minecraftcitiesnetwork.craftlink.paper.TestFiles;
import java.util.Optional;
import java.util.UUID;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class AppealScreenTest {

    @Test
    void aCodeIsShownWithTheAddressToTypeItAt() {
        Assertions.assertEquals("To appeal, go to forum.example.com/appeals\nand enter the code KXWT-4H7R",
                shown("https://forum.example.com/appeals/", "KXWT-4H7R"));
    }

    @Test
    void aLinkedPlayerIsToldToLogIn() {
        Assertions.assertEquals("To appeal, go to forum.example.com/appeals\nand log in",
                shown("https://forum.example.com/appeals/", null));
    }

    @Test
    void anAddressKeepsWhatAPlayerMustType() {
        Assertions.assertEquals("To appeal, go to example.com:8080/forum/index.php?appeals\nand log in",
                shown("http://example.com:8080/forum/index.php?appeals/", null));
    }

    @Test
    void whatTheForumSentIsNeverReadAsFormatting() {
        Assertions.assertTrue(shown("https://f/<red>x", "<b>").endsWith("f/<red>x\nand enter the code <b>"));
    }

    @Test
    void nothingToAddStaysNothing() {
        AppealScreen screen = new AppealScreen((player, name, ownBan, limit) -> Optional.empty(), TestFiles.shippedMessages());

        Assertions.assertEquals(Optional.empty(), screen.lines(new UUID(7, 7), "Notch", () -> true));
    }

    private static @NotNull String shown(@NotNull String url, @Nullable String code) {
        AppealScreen screen = new AppealScreen((player, name, ownBan, limit) -> {
            Assertions.assertEquals(3, limit.toSeconds());
            return Optional.of(new AppealCode(url, code));
        }, TestFiles.shippedMessages());
        return PlainTextComponentSerializer.plainText()
                .serialize(screen.lines(new UUID(7, 7), "Notch", () -> true).orElseThrow());
    }
}
