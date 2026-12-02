package com.minecraftcitiesnetwork.craftlink.paper.command;

import com.minecraftcitiesnetwork.craftlink.link.LinkResult;
import com.minecraftcitiesnetwork.craftlink.link.LinkService;
import com.minecraftcitiesnetwork.craftlink.paper.message.MessageKeys;
import com.minecraftcitiesnetwork.pluginInfrastructure.configurate.MessageContainer;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import java.util.UUID;
import java.util.concurrent.Executor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

/** /link: gives the player a one-time link to finish linking on the forum. */
@SuppressWarnings("UnstableApiUsage")
public final class LinkCommand {

    public static final String DESCRIPTION = "Link your Minecraft account to your forum account";
    public static final String LINK_PERMISSION = "craftlink.command.link";

    private LinkCommand() {
    }

    public static @NotNull LiteralCommandNode<CommandSourceStack> create(@NotNull LinkService links,
                                                                        @NotNull LinkReplies replies,
                                                                        @NotNull MessageContainer messages,
                                                                        @NotNull Executor mainThread) {
        return Commands.literal("link")
                .requires(source -> source.getSender().hasPermission(LINK_PERMISSION))
                .executes(context -> link(links, replies, messages, mainThread, context))
                .build();
    }

    private static int link(@NotNull LinkService links, @NotNull LinkReplies replies, @NotNull MessageContainer messages,
                            @NotNull Executor mainThread, @NotNull CommandContext<CommandSourceStack> context) {
        CommandSender sender = context.getSource().getSender();
        if (!(sender instanceof Player player)) {
            sender.sendMessage(messages.messageFor(MessageKeys.LINK_PLAYERS_ONLY));
            return Command.SINGLE_SUCCESS;
        }
        UUID id = player.getUniqueId();
        String name = player.getName();
        links.requestLink(id, name)
                // Stopping: the one case LinkService fails. Said as unavailable, like a broken setup.
                .exceptionally(stopping -> new LinkResult.Unavailable())
                .thenAcceptAsync(result -> {
                    if (player.isOnline()) {
                        player.sendMessage(replies.reply(result));
                    }
                }, mainThread);
        return Command.SINGLE_SUCCESS;
    }
}
