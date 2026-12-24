package com.minecraftcitiesnetwork.craftlink.paper.appeal;

import com.minecraftcitiesnetwork.craftlink.forum.AppealCode;
import com.minecraftcitiesnetwork.craftlink.paper.message.MessageKeys;
import com.minecraftcitiesnetwork.pluginInfrastructure.configurate.MessageContainer;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.NotNull;

/** The lines on the ban screen that say how to appeal. */
public final class AppealScreen {

    /** For everything together: the player waits, and so may other logins. */
    private static final Duration LIMIT = Duration.ofSeconds(3);
    // Players type the address, and a browser needs neither end of it.
    private static final Pattern NOT_TYPED = Pattern.compile("^https?://|/+$");

    private final Codes codes;
    private final MessageContainer messages;

    public AppealScreen(@NotNull Codes codes, @NotNull MessageContainer messages) {
        this.codes = codes;
        this.messages = messages;
    }

    /**
     * Empty when there is nothing to add. Waits at most 3 seconds.
     *
     * @param ownBan whether a ban that keeps the player out was given to them; may be called on another thread
     */
    public @NotNull Optional<Component> lines(@NotNull UUID player, @NotNull String name, @NotNull Supplier<Boolean> ownBan) {
        return this.codes.forBanned(player, name, ownBan, LIMIT).map(this::lines);
    }

    private @NotNull Component lines(@NotNull AppealCode appeal) {
        String url = NOT_TYPED.matcher(appeal.url()).replaceAll("");
        return appeal.code() == null
                ? this.messages.messageFor(MessageKeys.APPEAL_SCREEN_LINKED, MessageContainer.value("url", url))
                : this.messages.messageFor(MessageKeys.APPEAL_SCREEN_CODE, MessageContainer.value("url", url),
                        MessageContainer.value("code", appeal.code()));
    }

    /** {@code AppealCodes.forBanned}. */
    @FunctionalInterface
    public interface Codes {

        @NotNull Optional<AppealCode> forBanned(@NotNull UUID player, @NotNull String name, @NotNull Supplier<Boolean> ownBan,
                                                @NotNull Duration limit);
    }
}
