package com.minecraftcitiesnetwork.craftlink.paper.message;

import com.minecraftcitiesnetwork.craftlink.paper.TestFiles;
import com.minecraftcitiesnetwork.craftlink.paper.config.PluginFiles;
import com.minecraftcitiesnetwork.pluginInfrastructure.configurate.MessageContainer;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.ConfigurationNode;

class MessagesMergeTest {

    @Test
    void theOperatorsWordingWinsAndMissingKeysComeFromTheShippedFile() throws IOException {
        ConfigurationNode operator = PluginFiles.parse(
                "link:\n  unavailable: 'Ask an admin.'\n".getBytes(StandardCharsets.UTF_8));
        operator.mergeFrom(TestFiles.bundledNode("messages.yml"));
        MessageContainer messages = new MessageContainer();

        messages.load(operator);

        Assertions.assertEquals("Ask an admin.", messages.miniMessageFormattedFor(MessageKeys.LINK_UNAVAILABLE));
        Assertions.assertEquals(TestFiles.shippedMessages().miniMessageFormattedFor(MessageKeys.LINK_LINKED),
                messages.miniMessageFormattedFor(MessageKeys.LINK_LINKED));
    }
}
