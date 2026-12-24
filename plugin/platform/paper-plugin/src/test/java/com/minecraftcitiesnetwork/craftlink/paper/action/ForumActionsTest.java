package com.minecraftcitiesnetwork.craftlink.paper.action;

import com.minecraftcitiesnetwork.craftlink.paper.config.CraftLinkSettings;
import com.minecraftcitiesnetwork.craftlink.paper.config.PluginFiles;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class ForumActionsTest {

    @Test
    void aReloadTurnsThemOffAndOnAgain() throws IOException {
        AtomicReference<CraftLinkSettings> settings = new AtomicReference<>(settings(false));
        Supplier<ForumActions> actions = ForumActions.live(settings::get, () -> Set.of("punishment"));
        Assertions.assertEquals(Set.of("punishment"), actions.get().offered());

        settings.set(settings(true));
        Assertions.assertEquals(Set.of(), actions.get().offered());

        settings.set(settings(false));
        Assertions.assertEquals(Set.of("punishment"), actions.get().offered());
    }

    @Test
    void whatTheModulesOfferIsReadEachTime() throws IOException {
        AtomicReference<Set<String>> available = new AtomicReference<>(Set.of());
        CraftLinkSettings settings = settings(false);
        Supplier<ForumActions> actions = ForumActions.live(() -> settings, available::get);
        Assertions.assertEquals(Set.of(), actions.get().offered());

        available.set(Set.of("punishment", "deportation"));
        Assertions.assertEquals(Set.of("punishment", "deportation"), actions.get().offered());
    }

    private static @NotNull CraftLinkSettings settings(boolean refuse) throws IOException {
        String yaml = "forum-url: https://f\napi-key: k\nrefuse-forum-actions: " + refuse + "\non-link:\n  commands: []\n";
        CraftLinkSettings settings = PluginFiles.parse(yaml.getBytes(StandardCharsets.UTF_8)).get(CraftLinkSettings.class);
        Assertions.assertNotNull(settings);
        return settings;
    }
}
