package com.minecraftcitiesnetwork.craftlink.paper.config;

import com.minecraftcitiesnetwork.craftlink.paper.TestFiles;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.serialize.SerializationException;

class CraftLinkSettingsTest {

    @Test
    void theBundledConfigParsesWithItsDefaults() throws SerializationException {
        CraftLinkSettings settings = TestFiles.bundledNode("config.yml").get(CraftLinkSettings.class);

        Assertions.assertNotNull(settings);
        Assertions.assertEquals("https://forum.example.com", settings.forumUrl());
        Assertions.assertEquals("", settings.apiKey());
        Assertions.assertEquals(10, settings.pollIntervalSeconds());
        Assertions.assertTrue(settings.onLink().commands().isEmpty());
    }

    @Test
    void aPollIntervalBelowTwoSecondsIsRaisedToTwo() throws IOException {
        Assertions.assertEquals(2, parse(yaml("1")).pollIntervalSeconds());
    }

    @Test
    void aPollIntervalOfTwoSecondsIsKept() throws IOException {
        Assertions.assertEquals(2, parse(yaml("2")).pollIntervalSeconds());
    }

    @Test
    void aMissingPollIntervalUsesTenSeconds() throws IOException {
        Assertions.assertEquals(10, parse("forum-url: https://f\napi-key: k\non-link:\n  commands: []\n")
                .pollIntervalSeconds());
    }

    @Test
    void trailingSlashesAreRemovedFromTheForumUrl() throws IOException {
        Assertions.assertEquals("https://forum.example.com",
                parse("forum-url: https://forum.example.com//\napi-key: k\non-link:\n  commands: []\n").forumUrl());
    }

    @Test
    void aMissingApiKeyFailsTheLoad() {
        Assertions.assertThrows(SerializationException.class,
                () -> parse("forum-url: https://f\non-link:\n  commands: []\n"));
    }

    @Test
    void theConnectionCarriesTheUrlAndKey() throws IOException {
        CraftLinkSettings settings = parse(yaml("10"));

        Assertions.assertEquals("https://f", settings.connection().baseUrl());
        Assertions.assertEquals("k", settings.connection().apiKey());
    }

    private static @NotNull String yaml(@NotNull String poll) {
        return "forum-url: https://f\napi-key: k\npoll-interval-seconds: " + poll + "\non-link:\n  commands: []\n";
    }

    private static @NotNull CraftLinkSettings parse(@NotNull String yaml) throws IOException {
        CraftLinkSettings settings = PluginFiles.parse(yaml.getBytes(StandardCharsets.UTF_8)).get(CraftLinkSettings.class);
        Assertions.assertNotNull(settings);
        return settings;
    }
}
