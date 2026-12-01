package com.minecraftcitiesnetwork.craftlink;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;

/** The API contract samples in contract/v1, read from the test classpath. */
public final class ContractSamples {

    private ContractSamples() {
    }

    public static @NotNull String read(@NotNull String name) {
        try (InputStream stream = ContractSamples.class.getResourceAsStream("/v1/" + name)) {
            Assertions.assertNotNull(stream, name + " is not in contract/v1");
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
