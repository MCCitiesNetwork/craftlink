package com.minecraftcitiesnetwork.craftlink.paper.message;

import com.minecraftcitiesnetwork.craftlink.paper.TestFiles;
import com.minecraftcitiesnetwork.pluginInfrastructure.configurate.MessageContainer;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class MessageKeysTest {

    @Test
    void everyDeclaredKeyIsPresentInTheShippedFile() throws IllegalAccessException {
        MessageContainer messages = TestFiles.shippedMessages();
        for (String key : declaredKeys()) {
            Assertions.assertNotEquals(key, messages.miniMessageFormattedFor(key),
                    "MessageKeys declares '" + key + "' but messages.yml has no such key");
        }
    }

    @Test
    void everyShippedKeyHasADeclaredConstant() throws IllegalAccessException {
        Set<String> declared = new HashSet<>(declaredKeys());
        for (String key : TestFiles.shippedMessageKeys()) {
            Assertions.assertTrue(declared.contains(key),
                    "messages.yml defines '" + key + "' but MessageKeys has no constant for it");
        }
    }

    private static @NotNull List<String> declaredKeys() throws IllegalAccessException {
        List<String> keys = new ArrayList<>();
        for (Field field : MessageKeys.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) && field.getType() == String.class) {
                keys.add((String) field.get(null));
            }
        }
        Assertions.assertTrue(keys.size() >= 10, "reflection found too few keys; the walk is broken");
        return keys;
    }
}
