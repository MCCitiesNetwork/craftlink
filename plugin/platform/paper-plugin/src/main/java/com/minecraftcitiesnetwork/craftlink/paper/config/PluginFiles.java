package com.minecraftcitiesnetwork.craftlink.paper.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.jetbrains.annotations.NotNull;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.yaml.NodeStyle;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

/**
 * Reads the operator's YAML files. Nothing here ever writes to an operator's file once it exists, because
 * re-saving would strip their comments and reorder their keys.
 */
public final class PluginFiles {

    private PluginFiles() {
    }

    /**
     * An operator's file and the bundled default it was compared against.
     *
     * @param operator the operator's file, as they wrote it
     * @param bundled the default shipped in the jar
     * @param missingKeys keys the bundled default has and the operator's file lacks
     */
    public record Loaded(@NotNull ConfigurationNode operator, @NotNull ConfigurationNode bundled,
                         @NotNull List<String> missingKeys) {

        /**
         * A copy of the operator's file with keys it lacks filled from the bundled one, in memory only.
         * Their wording wins, and {@link #operator()} stays as they wrote it.
         */
        public @NotNull ConfigurationNode withDefaults() {
            return this.operator.copy().mergeFrom(this.bundled);
        }
    }

    /**
     * Loads {@code <fileName>} from the data folder. The bundled copy is written there only when the file is
     * absent, and to {@code defaults/<fileName>} on every load, so operators can diff it after an upgrade.
     */
    public static @NotNull Loaded load(@NotNull Path dataFolder, @NotNull String fileName,
                                       byte @NotNull [] bundledBytes) throws IOException {
        Path live = dataFolder.resolve(fileName);
        Path reference = dataFolder.resolve("defaults").resolve(fileName);
        Files.createDirectories(reference.getParent());
        // Rewritten only when it differs, so a normal start writes nothing.
        if (Files.notExists(reference) || !Arrays.equals(Files.readAllBytes(reference), bundledBytes)) {
            Files.write(reference, bundledBytes);
        }
        if (Files.notExists(live)) {
            Files.write(live, bundledBytes);
        }
        ConfigurationNode operator = loader().path(live).build().load();
        ConfigurationNode bundled = parse(bundledBytes);
        return new Loaded(operator, bundled, ConfigKeyGaps.missingKeys(bundled, operator));
    }

    /** Parses YAML held in memory, such as a file read from the jar. */
    public static @NotNull ConfigurationNode parse(byte @NotNull [] yaml) throws IOException {
        return loader().buildAndLoadString(new String(yaml, StandardCharsets.UTF_8));
    }

    private static @NotNull YamlConfigurationLoader.Builder loader() {
        return YamlConfigurationLoader.builder().nodeStyle(NodeStyle.BLOCK);
    }
}
