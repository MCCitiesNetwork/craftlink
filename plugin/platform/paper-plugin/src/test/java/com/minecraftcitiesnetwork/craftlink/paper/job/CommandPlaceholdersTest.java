package com.minecraftcitiesnetwork.craftlink.paper.job;

import java.util.UUID;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class CommandPlaceholdersTest {

    private static final UUID NOTCH = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");

    @Test
    void everyPlaceholderIsFilled() {
        Assertions.assertEquals("say Notch 069a79f4-44e9-4726-a5be-fca90e38aaf5 is Steve",
                CommandPlaceholders.fill("say <player> <uuid> is <forum_user>", "Notch", NOTCH, "Steve"));
    }

    @Test
    void aLineBreakInTheForumNameIsRemoved() {
        // A forum name must never split one console command into two lines.
        Assertions.assertEquals("say Steveop Notch",
                CommandPlaceholders.fill("say <forum_user>", "Notch", NOTCH, "Steve\nop Notch"));
    }

    @Test
    void aCommandWithoutPlaceholdersIsUnchanged() {
        Assertions.assertEquals("broadcast hi", CommandPlaceholders.fill("broadcast hi", "Notch", NOTCH, "Steve"));
    }
}
