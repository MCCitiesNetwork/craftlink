package com.minecraftcitiesnetwork.craftlink.paper;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.spongepowered.configurate.ConfigurationNode;

class PluginDescriptorTest {

    @Test
    void theDescriptorNamesTheMainClassAndHasItsVersionExpanded() {
        String descriptor = new String(TestFiles.bundled("paper-plugin.yml"), StandardCharsets.UTF_8);

        Assertions.assertTrue(descriptor.contains("main: " + CraftLinkPlugin.class.getName()));
        Assertions.assertFalse(descriptor.contains("${"), "the version placeholder was not expanded");
    }

    @ParameterizedTest
    @ValueSource(strings = {"LibertyBans", "Deportation", "Votifier"})
    void aPluginOnlyAModuleNeedsIsOptionalAndItsClassesAreInReach(String plugin) {
        ConfigurationNode dependency = TestFiles.bundledNode("paper-plugin.yml").node("dependencies", "server", plugin);

        Assertions.assertEquals("BEFORE", dependency.node("load").getString());
        Assertions.assertFalse(dependency.node("required").getBoolean(true));
        Assertions.assertTrue(dependency.node("join-classpath").getBoolean(false));
    }
}
