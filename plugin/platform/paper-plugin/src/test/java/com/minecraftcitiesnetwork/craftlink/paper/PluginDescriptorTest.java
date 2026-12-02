package com.minecraftcitiesnetwork.craftlink.paper;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class PluginDescriptorTest {

    @Test
    void theDescriptorNamesTheMainClassAndHasItsVersionExpanded() {
        String descriptor = new String(TestFiles.bundled("paper-plugin.yml"), StandardCharsets.UTF_8);

        Assertions.assertTrue(descriptor.contains("main: " + CraftLinkPlugin.class.getName()));
        Assertions.assertFalse(descriptor.contains("${"), "the version placeholder was not expanded");
    }
}
