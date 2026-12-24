package com.minecraftcitiesnetwork.craftlink.deportation;

import com.minecraftcitiesnetwork.craftlink.paper.CraftLinkPlugin;
import com.minecraftcitiesnetwork.pluginInfrastructure.modules.SimplePluginModule;
import java.nio.file.Path;
import java.util.logging.Level;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Shows the mutes that Deportation gives as deportations, and lets staff lift and change them. */
public final class DeportationModule extends SimplePluginModule<CraftLinkPlugin> {

    // Null while not connected to Deportation.
    private @Nullable Runnable disconnect;

    public DeportationModule() {
    }

    @Override
    public void initialize(@NotNull CraftLinkPlugin plugin, @NotNull Path dataFolder) {
        super.initialize(plugin, dataFolder);
        if (!plugin.getServer().getPluginManager().isPluginEnabled("Deportation")) {
            plugin.getLogger().info("Deportation is not installed, so its module has nothing to do.");
            return;
        }
        try {
            this.disconnect = DeportationBinding.connect(plugin);
        } catch (LinkageError error) {
            plugin.getLogger().log(Level.SEVERE,
                    "Deportation is enabled but this module can't use it; update it to 2.2.2 or later.", error);
        }
    }

    @Override
    public void shutdown(@NotNull CraftLinkPlugin plugin) {
        Runnable connected = this.disconnect;
        if (connected != null) {
            this.disconnect = null;
            connected.run();
        }
        super.shutdown(plugin);
    }
}
