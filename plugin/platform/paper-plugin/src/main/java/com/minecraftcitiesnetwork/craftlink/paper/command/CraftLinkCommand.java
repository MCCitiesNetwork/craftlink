package com.minecraftcitiesnetwork.craftlink.paper.command;

import com.minecraftcitiesnetwork.craftlink.paper.message.MessageKeys;
import com.minecraftcitiesnetwork.craftlink.poll.Poller;
import com.minecraftcitiesnetwork.pluginInfrastructure.configurate.MessageContainer;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;

/** /craftlink status and /craftlink reload, for staff. */
@SuppressWarnings("UnstableApiUsage")
public final class CraftLinkCommand {

    public static final String DESCRIPTION = "See or reload CraftLink's connection to the forum";
    public static final String STATUS_PERMISSION = "craftlink.command.status";
    public static final String RELOAD_PERMISSION = "craftlink.command.reload";

    private CraftLinkCommand() {
    }

    /**
     * @param reload reloads the files; completes with false, and keeps the old settings, when they don't load
     */
    public static @NotNull LiteralCommandNode<CommandSourceStack> create(@NotNull Poller poller,
                                                                        @NotNull StatusReplies status,
                                                                        @NotNull Supplier<String> forumUrl,
                                                                        @NotNull Supplier<CompletableFuture<Boolean>> reload,
                                                                        @NotNull MessageContainer messages,
                                                                        @NotNull Executor mainThread) {
        return Commands.literal("craftlink")
                .requires(source -> source.getSender().hasPermission(STATUS_PERMISSION)
                        || source.getSender().hasPermission(RELOAD_PERMISSION))
                .then(Commands.literal("status")
                        .requires(source -> source.getSender().hasPermission(STATUS_PERMISSION))
                        .executes(context -> {
                            CommandSender sender = context.getSource().getSender();
                            for (Component line : status.lines(poller.status(), forumUrl.get())) {
                                sender.sendMessage(line);
                            }
                            return Command.SINGLE_SUCCESS;
                        }))
                .then(Commands.literal("reload")
                        .requires(source -> source.getSender().hasPermission(RELOAD_PERMISSION))
                        .executes(context -> {
                            CommandSender sender = context.getSource().getSender();
                            reload.get()
                                    .thenCompose(loaded -> loaded
                                            // The files loaded; an unreachable forum is shown by /craftlink status.
                                            ? poller.handshake().handle((state, ex) -> true)
                                            : CompletableFuture.completedFuture(false))
                                    .exceptionally(ex -> false)
                                    .thenAcceptAsync(loaded -> sender.sendMessage(messages.messageFor(
                                            loaded ? MessageKeys.RELOAD_SUCCESS : MessageKeys.RELOAD_FAILED)), mainThread);
                            return Command.SINGLE_SUCCESS;
                        }))
                .build();
    }
}
