package com.minecraftcitiesnetwork.craftlink.libertybans;

import com.minecraftcitiesnetwork.craftlink.paper.CraftLinkPlugin;
import com.minecraftcitiesnetwork.pluginInfrastructure.modules.SimplePluginModule;
import java.net.InetAddress;
import java.nio.file.Path;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.logging.Level;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Supplies LibertyBans' punishments to CraftLink, and shows banned players how to appeal. Does nothing on a server without LibertyBans. */
public final class LibertyBansModule extends SimplePluginModule<CraftLinkPlugin> {

    /** Null while not connected. */
    private @Nullable Runnable disconnect;

    @Override
    public void initialize(@NotNull CraftLinkPlugin plugin, @NotNull Path dataFolder) {
        super.initialize(plugin, dataFolder);
        if (!plugin.getServer().getPluginManager().isPluginEnabled("LibertyBans")) {
            plugin.getLogger().info("LibertyBans isn't running, so its module has nothing to do.");
            return;
        }
        try {
            // Every LibertyBans type is behind the binding, so this class loads without them.
            BiPredicate<UUID, InetAddress> ownBan = LibertyBansBinding.ownBan();
            this.disconnect = LibertyBansBinding.connect(plugin.punishments());
            // Without online mode anyone can use anyone's name, and would get a code to link that account.
            if (plugin.getServer().getOnlineMode()) {
                registerListener(new BanScreenListener(plugin.appeals()::lines, ownBan));
            }
        } catch (LinkageError error) {
            plugin.getLogger().log(Level.SEVERE, "LibertyBans is running, but CraftLink can't use this version of it, "
                    + "so its punishments aren't sent to the forum.", error);
        }
    }

    @Override
    public void shutdown(@NotNull CraftLinkPlugin plugin) {
        unregisterListeners();
        Runnable connected = this.disconnect;
        if (connected != null) {
            connected.run();
            this.disconnect = null;
        }
        super.shutdown(plugin);
    }
}
