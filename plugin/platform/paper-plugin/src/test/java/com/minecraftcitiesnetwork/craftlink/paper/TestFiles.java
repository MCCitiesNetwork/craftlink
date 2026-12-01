package com.minecraftcitiesnetwork.craftlink.paper;

import com.minecraftcitiesnetwork.craftlink.paper.config.ConfigKeyGaps;
import com.minecraftcitiesnetwork.craftlink.paper.config.PluginFiles;
import com.minecraftcitiesnetwork.pluginInfrastructure.configurate.MessageContainer;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;
import org.spongepowered.configurate.BasicConfigurationNode;
import org.spongepowered.configurate.ConfigurationNode;

/** The files shipped in the jar, read from the test classpath. */
public final class TestFiles {

    private TestFiles() {
    }

    public static byte @NotNull [] bundled(@NotNull String fileName) {
        try (InputStream stream = TestFiles.class.getResourceAsStream("/" + fileName)) {
            Assertions.assertNotNull(stream, fileName + " is not on the classpath");
            return stream.readAllBytes();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    public static @NotNull ConfigurationNode bundledNode(@NotNull String fileName) {
        try {
            return PluginFiles.parse(bundled(fileName));
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    /** The shipped messages.yml, loaded the way the plugin loads it. */
    public static @NotNull MessageContainer shippedMessages() {
        MessageContainer messages = new MessageContainer();
        messages.load(bundledNode("messages.yml"));
        return messages;
    }

    /** Every dotted message key in the shipped messages.yml, except {@code prefix}. */
    public static @NotNull List<String> shippedMessageKeys() {
        // Against an empty node every leaf is missing, so this lists them all.
        List<String> keys = new ArrayList<>(ConfigKeyGaps.missingKeys(bundledNode("messages.yml"),
                BasicConfigurationNode.root()));
        keys.remove("prefix");
        return keys;
    }
}
