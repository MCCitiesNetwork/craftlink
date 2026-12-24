package com.minecraftcitiesnetwork.craftlink.libertybans;

import java.net.InetAddress;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.function.BiPredicate;
import org.jetbrains.annotations.NotNull;
import space.arim.libertybans.api.LibertyBans;
import space.arim.libertybans.api.PunishmentType;
import space.arim.libertybans.api.punish.Punishment;
import space.arim.libertybans.api.select.SelectionPredicate;
import space.arim.libertybans.api.select.SortPunishments;

/**
 * Whether a ban that keeps a player out of this server was given to that player. A ban on their
 * address may be meant for someone else in the house, who could otherwise be read about, or appealed for.
 */
final class OwnBan implements BiPredicate<UUID, InetAddress> {

    /** The caller gives up after 3 seconds for everything, and interrupts this. */
    private static final Duration ANSWER_LIMIT = Duration.ofSeconds(3);

    private final LibertyBans libertyBans;
    private final Duration answerLimit;

    OwnBan(@NotNull LibertyBans libertyBans) {
        this(libertyBans, ANSWER_LIMIT);
    }

    /** For tests, which can't wait as long. */
    OwnBan(@NotNull LibertyBans libertyBans, @NotNull Duration answerLimit) {
        this.libertyBans = libertyBans;
        this.answerLimit = answerLimit;
    }

    @Override
    public boolean test(@NotNull UUID player, @NotNull InetAddress address) {
        // All of them, because a ban on the address can come before the player's own.
        List<Punishment> bans = new LibertyBansAnswers(this.answerLimit).await(LibertyBansAnswers.ask(
                () -> this.libertyBans.getSelector().selectionByApplicabilityBuilder(player, address)
                        .type(PunishmentType.BAN)
                        .scopes(SelectionPredicate.matchingAnyOf(this.libertyBans.getScopeManager().scopesApplicableToCurrentServer()))
                        .selectActiveOnly()
                        .build().getAllSpecificPunishments(SortPunishments.NEWEST_FIRST)));
        return bans.stream().anyMatch(ban -> LibertyBansRecords.toRecord(ban)
                .filter(record -> record.player().equals(player)).isPresent());
    }
}
