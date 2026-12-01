package com.minecraftcitiesnetwork.craftlink.paper.command;

import com.minecraftcitiesnetwork.craftlink.paper.TestFiles;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class PermissionsDeclaredTest {

    @Test
    void everyCommandPermissionIsDeclaredWithADefault() {
        String descriptor = new String(TestFiles.bundled("paper-plugin.yml"), StandardCharsets.UTF_8);
        for (String node : List.of(LinkCommand.LINK_PERMISSION, CraftLinkCommand.STATUS_PERMISSION,
                CraftLinkCommand.RELOAD_PERMISSION)) {
            Assertions.assertTrue(descriptor.contains("  " + node + ":"), node + " is not declared");
        }
    }
}
