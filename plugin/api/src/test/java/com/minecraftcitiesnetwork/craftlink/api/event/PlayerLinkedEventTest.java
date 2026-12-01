package com.minecraftcitiesnetwork.craftlink.api.event;

import java.util.UUID;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class PlayerLinkedEventTest {

    @Test
    void theEventCarriesThePlayerAndForumAccount() {
        UUID player = UUID.randomUUID();

        PlayerLinkedEvent event = new PlayerLinkedEvent(player, "Notch", 3, "Steve");

        Assertions.assertEquals(player, event.player());
        Assertions.assertEquals("Notch", event.playerName());
        Assertions.assertEquals(3, event.forumUserId());
        Assertions.assertEquals("Steve", event.forumUsername());
        Assertions.assertSame(PlayerLinkedEvent.getHandlerList(), event.getHandlers());
    }
}
