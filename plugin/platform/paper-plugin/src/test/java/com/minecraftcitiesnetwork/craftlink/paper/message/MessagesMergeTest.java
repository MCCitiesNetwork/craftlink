package com.minecraftcitiesnetwork.craftlink.paper.message;

import com.minecraftcitiesnetwork.craftlink.paper.TestFiles;
import com.minecraftcitiesnetwork.craftlink.paper.config.PluginFiles;
import com.minecraftcitiesnetwork.pluginInfrastructure.configurate.MessageContainer;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** messages.yml as the plugin loads it: through PluginFiles, from a data folder. */
class MessagesMergeTest {

    private static final String OPERATOR = "link:\n  unavailable: 'Ask an admin.'\n";

    @TempDir
    Path dataFolder;

    @Test
    void theOperatorsWordingWinsAndMissingKeysComeFromTheShippedFile() throws IOException {
        Files.writeString(this.dataFolder.resolve("messages.yml"), OPERATOR);
        MessageContainer messages = new MessageContainer();

        messages.load(load().withDefaults());

        Assertions.assertEquals("Ask an admin.", messages.miniMessageFormattedFor(MessageKeys.LINK_UNAVAILABLE));
        Assertions.assertEquals(TestFiles.shippedMessages().miniMessageFormattedFor(MessageKeys.LINK_LINKED),
                messages.miniMessageFormattedFor(MessageKeys.LINK_LINKED));
    }

    @Test
    void theOperatorsFileIsNeverRewrittenAndTheDefaultsAreKeptBesideIt() throws IOException {
        Files.writeString(this.dataFolder.resolve("messages.yml"), OPERATOR);

        PluginFiles.Loaded loaded = load();
        loaded.withDefaults();

        Assertions.assertEquals(OPERATOR, Files.readString(this.dataFolder.resolve("messages.yml")),
                "re-saving would strip the operator's comments");
        Assertions.assertArrayEquals(TestFiles.bundled("messages.yml"),
                Files.readAllBytes(this.dataFolder.resolve("defaults/messages.yml")));
        Assertions.assertFalse(loaded.missingKeys().isEmpty(), "the keys the operator's file lacks are reported");
    }

    @Test
    void aFirstStartWritesTheBundledFile() throws IOException {
        PluginFiles.Loaded loaded = load();

        Assertions.assertArrayEquals(TestFiles.bundled("messages.yml"),
                Files.readAllBytes(this.dataFolder.resolve("messages.yml")));
        Assertions.assertTrue(loaded.missingKeys().isEmpty());
    }

    private PluginFiles.Loaded load() throws IOException {
        return PluginFiles.load(this.dataFolder, "messages.yml", TestFiles.bundled("messages.yml"));
    }
}
