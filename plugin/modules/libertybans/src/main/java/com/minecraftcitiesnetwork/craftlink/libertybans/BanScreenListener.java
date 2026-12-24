package com.minecraftcitiesnetwork.craftlink.libertybans;

import java.net.InetAddress;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.jetbrains.annotations.NotNull;

/** Adds how to appeal under LibertyBans' text when it refuses a login. Whatever goes wrong, that text stays. */
public final class BanScreenListener implements Listener {

    private final Lines lines;
    private final BiPredicate<UUID, InetAddress> ownBan;

    /** @param ownBan whether a ban that keeps this login out was given to the player */
    BanScreenListener(@NotNull Lines lines, @NotNull BiPredicate<UUID, InetAddress> ownBan) {
        this.lines = lines;
        this.ownBan = ownBan;
    }

    /** LibertyBans refuses at HIGH, so this comes after it. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onLogin(@NotNull AsyncPlayerPreLoginEvent event) {
        if (event.getLoginResult() == AsyncPlayerPreLoginEvent.Result.KICK_BANNED) {
            event.kickMessage(handle(event.getUniqueId(), event.getName(), event.getAddress(), event.kickMessage()));
        }
    }

    /** The text to show. Takes plain values, so a test needs no event. */
    @NotNull Component handle(@NotNull UUID player, @NotNull String name, @NotNull InetAddress address, @NotNull Component text) {
        try {
            // In an empty parent, so that the ban text's colours don't spread to what follows.
            return this.lines.lines(player, name, () -> this.ownBan.test(player, address))
                    .<Component>map(added -> Component.empty().append(text).appendNewline().appendNewline().append(added))
                    .orElse(text);
        } catch (RuntimeException | LinkageError failure) {
            return text;
        }
    }

    /** {@code AppealScreen.lines}. */
    @FunctionalInterface
    public interface Lines {

        @NotNull Optional<Component> lines(@NotNull UUID player, @NotNull String name, @NotNull Supplier<Boolean> ownBan);
    }
}
