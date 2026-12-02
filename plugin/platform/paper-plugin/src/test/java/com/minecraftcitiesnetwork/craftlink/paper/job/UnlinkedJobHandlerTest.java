package com.minecraftcitiesnetwork.craftlink.paper.job;

import com.google.gson.JsonObject;
import com.minecraftcitiesnetwork.craftlink.api.event.PlayerUnlinkedEvent;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import com.minecraftcitiesnetwork.craftlink.poll.Handoff;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.event.Event;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class UnlinkedJobHandlerTest {

    private static final UUID PLAYER = UUID.fromString("853c80ef-3c37-49fd-aa49-938b674adae6");
    private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");

    private final List<Event> events = new ArrayList<>();
    private final UnlinkedJobHandler handler = new UnlinkedJobHandler(this.events::add,
            new Handoff(Runnable::run, Clock.fixed(NOW, ZoneOffset.UTC)));

    @Test
    void theUnlinkedEventCarriesTheForumAccount() throws Exception {
        JsonObject payload = new JsonObject();
        payload.addProperty("forum_user_id", 4);
        payload.addProperty("forum_username", "Alex");

        this.handler.handle(new Job(13, "unlinked", PLAYER, "jeb_", payload), NOW.plusSeconds(50));

        PlayerUnlinkedEvent event = Assertions.assertInstanceOf(PlayerUnlinkedEvent.class, this.events.get(0));
        Assertions.assertEquals(PLAYER, event.player());
        Assertions.assertEquals("jeb_", event.playerName());
        Assertions.assertEquals(4, event.forumUserId());
        Assertions.assertEquals("Alex", event.forumUsername());
    }

    @Test
    void aJobWithoutTheForumAccountFails() {
        Assertions.assertThrows(ForumException.class,
                () -> this.handler.handle(new Job(13, "unlinked", PLAYER, "jeb_", new JsonObject()), NOW.plusSeconds(50)));
        Assertions.assertTrue(this.events.isEmpty());
    }
}
