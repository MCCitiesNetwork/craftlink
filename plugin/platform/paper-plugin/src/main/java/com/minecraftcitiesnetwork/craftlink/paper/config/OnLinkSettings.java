package com.minecraftcitiesnetwork.craftlink.paper.config;

import java.util.List;
import org.jetbrains.annotations.NotNull;
import org.spongepowered.configurate.objectmapping.ConfigSerializable;
import org.spongepowered.configurate.objectmapping.meta.Required;
import org.spongepowered.configurate.objectmapping.meta.Setting;

/** What this server does when a player links their account here. */
@ConfigSerializable
public record OnLinkSettings(@Setting("commands") @Required @NotNull List<String> commands) {

    public OnLinkSettings {
        commands = List.copyOf(commands);
    }
}
