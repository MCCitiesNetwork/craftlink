package com.minecraftcitiesnetwork.craftlink.libertybans;

import com.minecraftcitiesnetwork.craftlink.Stopping;
import com.minecraftcitiesnetwork.craftlink.punishment.HistoryCursor;
import com.minecraftcitiesnetwork.craftlink.punishment.HistoryPage;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentRecord;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentSource;
import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import space.arim.libertybans.api.LibertyBans;
import space.arim.libertybans.api.PlayerVictim;
import space.arim.libertybans.api.PunishmentType;
import space.arim.libertybans.api.punish.Punishment;
import space.arim.libertybans.api.select.SelectionOrderBuilder;
import space.arim.libertybans.api.select.SortPunishments;

/**
 * Reads punishments from LibertyBans. Every selection names its order: LibertyBans' default is newest first,
 * which with a limit would skip history without a word.
 */
final class LibertyBansSource implements PunishmentSource {

    private static final Duration ANSWER_LIMIT = Duration.ofSeconds(10);
    /** Names are only nice to have, and an unknown one may be looked up on the internet. */
    private static final Duration NAMES_LIMIT = Duration.ofSeconds(2);

    private final LibertyBans libertyBans;
    private final Duration answerLimit;
    private final Duration namesLimit;

    LibertyBansSource(@NotNull LibertyBans libertyBans) {
        this(libertyBans, ANSWER_LIMIT, NAMES_LIMIT);
    }

    /** For tests, which can't wait as long. */
    LibertyBansSource(@NotNull LibertyBans libertyBans, @NotNull Duration answerLimit, @NotNull Duration namesLimit) {
        this.libertyBans = libertyBans;
        this.answerLimit = answerLimit;
        this.namesLimit = namesLimit;
    }

    @Override
    public @NotNull String id() {
        return "libertybans";
    }

    @Override
    public @NotNull HistoryPage historyAfter(@Nullable HistoryCursor cursor, int limit) {
        // One extra, because seeking includes the cursor's own punishment.
        SelectionOrderBuilder selection = select().selectAll().limitToRetrieve(limit + 1);
        if (cursor != null) {
            selection = selection.seekAfter(cursor.startedAt(), cursor.id());
        }
        // By ID, not by position: the cursor's punishment may have been expunged since.
        List<Punishment> read = read(selection, SortPunishments.OLDEST_FIRST).stream()
                .filter(punishment -> cursor == null || punishment.getIdentifier() != cursor.id()).toList();
        List<Punishment> page = read.subList(0, Math.min(limit, read.size()));
        // From what was read, not from the records, so that a page of addresses alone moves the cursor too.
        HistoryCursor last = page.isEmpty() ? null
                : new HistoryCursor(page.getLast().getStartDate(), page.getLast().getIdentifier());
        return new HistoryPage(records(page), last, read.size() < limit);
    }

    @Override
    public @NotNull List<PunishmentRecord> active() {
        return records(read(select().selectActiveOnly(), SortPunishments.OLDEST_FIRST));
    }

    @Override
    public @NotNull Map<Long, PunishmentRecord> find(@NotNull Collection<Long> ids) {
        Map<Long, PunishmentRecord> found = new HashMap<>();
        // All are asked for before any is waited for, and they share one limit.
        List<CompletionStage<Optional<Punishment>>> answers = ask(() -> ids.stream()
                .<CompletionStage<Optional<Punishment>>>map(this.libertyBans.getSelector()::getHistoricalPunishmentById)
                .toList());
        long deadline = deadline(this.answerLimit);
        for (CompletionStage<Optional<Punishment>> answer : answers) {
            await(answer, deadline).flatMap(LibertyBansRecords::toRecord).ifPresent(record -> found.put(record.id(), record));
        }
        return found;
    }

    @Override
    public @NotNull List<PunishmentRecord> recentMutes(@NotNull UUID player, int limit) {
        return records(read(select().selectAll().victim(PlayerVictim.of(player)).type(PunishmentType.MUTE)
                .limitToRetrieve(limit), SortPunishments.NEWEST_FIRST));
    }

    @Override
    public @NotNull Map<UUID, String> names(@NotNull Set<UUID> players) {
        Map<UUID, CompletionStage<Optional<String>>> answers = new HashMap<>();
        for (UUID player : players) {
            try {
                answers.put(player, this.libertyBans.getUserResolver().lookupName(player));
            } catch (RejectedExecutionException restarting) {
                // Left out, like any name that can't be found now.
            }
        }
        Map<UUID, String> names = new HashMap<>();
        long deadline = deadline(this.namesLimit);
        answers.forEach((player, answer) -> {
            try {
                get(answer, deadline).ifPresent(name -> names.put(player, name));
            } catch (TimeoutException | ExecutionException missing) {
                // Left out. The rest may have been answered meanwhile.
            }
        });
        return names;
    }

    private @NotNull SelectionOrderBuilder select() {
        return this.libertyBans.getSelector().selectionBuilder();
    }

    private @NotNull List<Punishment> read(@NotNull SelectionOrderBuilder selection, @NotNull SortPunishments order) {
        return await(ask(() -> selection.build().getAllSpecificPunishments(order)), deadline(this.answerLimit));
    }

    private static @NotNull List<PunishmentRecord> records(@NotNull List<Punishment> punishments) {
        return punishments.stream().map(LibertyBansRecords::toRecord).flatMap(Optional::stream).toList();
    }

    private static <T> @NotNull T ask(@NotNull Supplier<T> question) {
        try {
            return question.get();
        } catch (RejectedExecutionException restarting) {
            // LibertyBans' threads are stopped while it restarts.
            throw unreadable(restarting);
        }
    }

    private <T> @NotNull T await(@NotNull CompletionStage<T> answer, long deadline) {
        try {
            return get(answer, deadline);
        } catch (TimeoutException slow) {
            throw new Unavailable("LibertyBans took over " + this.answerLimit.toSeconds() + " seconds to answer", slow);
        } catch (ExecutionException failed) {
            throw unreadable(failed.getCause());
        }
    }

    private static @NotNull Unavailable unreadable(@NotNull Throwable cause) {
        return new Unavailable("LibertyBans couldn't read its database", cause);
    }

    private static long deadline(@NotNull Duration limit) {
        return System.nanoTime() + limit.toNanos();
    }

    /** An answer that is already there is returned even when the deadline has passed. */
    private static <T> @NotNull T get(@NotNull CompletionStage<T> answer, long deadline)
            throws TimeoutException, ExecutionException {
        try {
            return answer.toCompletableFuture().get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (InterruptedException ex) {
            throw Stopping.interrupted(ex);
        } catch (CancellationException cancelled) {
            // LibertyBans gave up on it. To the sync, this exception would mean that CraftLink is stopping.
            throw new ExecutionException(cancelled);
        }
    }
}
