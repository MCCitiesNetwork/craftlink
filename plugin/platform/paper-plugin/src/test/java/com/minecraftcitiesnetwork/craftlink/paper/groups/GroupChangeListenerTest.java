package com.minecraftcitiesnetwork.craftlink.paper.groups;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class GroupChangeListenerTest {

    @Test
    void aChangedPlayerIsMarkedForAReport() {
        List<UUID> marked = new ArrayList<>();
        UUID player = UUID.randomUUID();

        new GroupChangeListener(marked::add).onChange(player);

        Assertions.assertEquals(List.of(player), marked);
    }
}
