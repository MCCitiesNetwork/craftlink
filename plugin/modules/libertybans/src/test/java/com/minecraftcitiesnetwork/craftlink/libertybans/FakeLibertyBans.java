package com.minecraftcitiesnetwork.craftlink.libertybans;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import space.arim.libertybans.api.LibertyBans;
import space.arim.libertybans.api.punish.Punishment;
import space.arim.libertybans.api.select.PunishmentSelector;
import space.arim.libertybans.api.select.SelectionOrder;
import space.arim.libertybans.api.select.SelectionOrderBuilder;
import space.arim.libertybans.api.select.SelectionPredicate;
import space.arim.libertybans.api.select.SortPunishments;
import space.arim.libertybans.api.user.UserResolver;
import space.arim.omnibus.util.concurrent.CentralisedFuture;
import space.arim.omnibus.util.concurrent.FactoryOfTheFuture;
import space.arim.omnibus.util.concurrent.impl.IndifferentFactoryOfTheFuture;

/**
 * Selects from punishments in memory as LibertyBans does: active ones only unless told otherwise, newest
 * first unless an order is given, and a seek that includes the punishment it names. LibertyBans' interfaces are
 * large, so they are proxies: anything not faked here throws {@link UnsupportedOperationException}.
 */
final class FakeLibertyBans {

    static final FactoryOfTheFuture FUTURES = new IndifferentFactoryOfTheFuture();

    /** History, in no particular order. */
    final List<FakePunishment> history = new ArrayList<>();
    /** The IDs of those in force. */
    final Set<Long> active = new HashSet<>();
    final Map<UUID, Supplier<CentralisedFuture<Optional<String>>>> names = new HashMap<>();
    /** What every selection answers instead, when set. It may throw. */
    @Nullable Supplier<CentralisedFuture<Object>> trouble;

    private final PunishmentSelector selector = fake(PunishmentSelector.class, (name, args) -> switch (name) {
        case "selectionBuilder" -> new Selection().builder();
        case "getHistoricalPunishmentById" -> answer(this.history.stream()
                .filter(punishment -> punishment.id() == (long) args[0]).findFirst());
        default -> throw new UnsupportedOperationException(name);
    });
    private final UserResolver users = fake(UserResolver.class, (name, args) -> switch (name) {
        case "lookupName" -> this.names.getOrDefault((UUID) args[0], () -> FUTURES.completedFuture(Optional.empty())).get();
        default -> throw new UnsupportedOperationException(name);
    });
    final LibertyBans api = fake(LibertyBans.class, (name, args) -> switch (name) {
        case "getSelector" -> this.selector;
        case "getUserResolver" -> this.users;
        default -> throw new UnsupportedOperationException(name);
    });

    private @NotNull Object answer(@NotNull Object value) {
        return this.trouble == null ? FUTURES.completedFuture(value) : this.trouble.get();
    }

    private final class Selection {

        private boolean activeOnly = true;
        private int limit;
        private Instant seekStart = Instant.EPOCH;
        private long seekId;
        private @Nullable SelectionPredicate<?> types;
        private @Nullable SelectionPredicate<?> victims;

        @NotNull SelectionOrderBuilder builder() {
            SelectionOrderBuilder[] builder = new SelectionOrderBuilder[1];
            builder[0] = fake(SelectionOrderBuilder.class, (name, args) -> {
                switch (name) {
                    case "selectActiveOnly" -> this.activeOnly = (boolean) args[0];
                    case "limitToRetrieve" -> this.limit = (int) args[0];
                    case "types" -> this.types = (SelectionPredicate<?>) args[0];
                    case "victims" -> this.victims = (SelectionPredicate<?>) args[0];
                    case "seekAfter" -> {
                        this.seekStart = (Instant) args[0];
                        this.seekId = (long) args[1];
                    }
                    case "build" -> {
                        return order();
                    }
                    default -> throw new UnsupportedOperationException(name);
                }
                return builder[0];
            });
            return builder[0];
        }

        private @NotNull SelectionOrder order() {
            return fake(SelectionOrder.class, (name, args) -> switch (name) {
                case "getAllSpecificPunishments" -> answer(select((SortPunishments[]) args[0]));
                default -> throw new UnsupportedOperationException(name);
            });
        }

        private @NotNull List<Punishment> select(@NotNull SortPunishments @NotNull [] order) {
            Comparator<FakePunishment> oldestFirst = Comparator.comparing(FakePunishment::getStartDate)
                    .thenComparing(FakePunishment::getIdentifier);
            return FakeLibertyBans.this.history.stream()
                    .filter(punishment -> !this.activeOnly || FakeLibertyBans.this.active.contains(punishment.id()))
                    .filter(punishment -> matches(this.types, punishment.type()) && matches(this.victims, punishment.victim()))
                    .filter(punishment -> punishment.start().isAfter(this.seekStart)
                            || punishment.start().equals(this.seekStart) && punishment.id() >= this.seekId)
                    .sorted(switch (order[0]) {
                        case OLDEST_FIRST -> oldestFirst;
                        case NEWEST_FIRST -> oldestFirst.reversed();
                        default -> throw new UnsupportedOperationException(order[0].name());
                    })
                    .limit(this.limit == 0 ? Long.MAX_VALUE : this.limit)
                    .<Punishment>map(punishment -> punishment).toList();
        }

        private static boolean matches(@Nullable SelectionPredicate<?> predicate, @NotNull Object value) {
            return predicate == null || predicate.acceptedValues().contains(value);
        }
    }

    /** What a faked method does. */
    private interface Methods {

        @NotNull Object call(@NotNull String name, @Nullable Object @NotNull [] args);
    }

    private static <T> @NotNull T fake(@NotNull Class<T> type, @NotNull Methods methods) {
        InvocationHandler handler = (proxy, method, args) -> method.isDefault()
                ? InvocationHandler.invokeDefault(proxy, method, args) : methods.call(method.getName(), args);
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }
}
