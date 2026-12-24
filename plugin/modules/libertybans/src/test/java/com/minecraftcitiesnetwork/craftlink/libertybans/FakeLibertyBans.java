package com.minecraftcitiesnetwork.craftlink.libertybans;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import space.arim.libertybans.api.LibertyBans;
import space.arim.libertybans.api.NetworkAddress;
import space.arim.libertybans.api.PunishmentType;
import space.arim.libertybans.api.punish.EnforcementOptions;
import space.arim.libertybans.api.punish.Punishment;
import space.arim.libertybans.api.punish.PunishmentEditor;
import space.arim.libertybans.api.punish.PunishmentRevoker;
import space.arim.libertybans.api.punish.RevocationOrder;
import space.arim.libertybans.api.scope.ScopeManager;
import space.arim.libertybans.api.scope.ServerScope;
import space.arim.libertybans.api.select.PunishmentSelector;
import space.arim.libertybans.api.select.SelectionByApplicability;
import space.arim.libertybans.api.select.SelectionByApplicabilityBuilder;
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
    /** Every write and enforcement asked for, in order. */
    final List<String> calls = Collections.synchronizedList(new ArrayList<>());
    /** What a write or enforcement of this name answers instead, once it has taken effect. */
    final Map<String, Supplier<CentralisedFuture<Object>>> troubleAfter = new HashMap<>();
    /** Runs before a write takes effect; may throw. */
    Runnable beforeWrite = () -> { };
    /** Runs once a write has taken effect. */
    Runnable afterWrite = () -> { };
    final ServerScope global = scope("global");
    final ServerScope here = scope("here");
    /** The last question about what applies to a login. */
    @Nullable Applicable askedFor;

    /** A login, and the scopes it was asked about. */
    record Applicable(@NotNull UUID uuid, @NotNull NetworkAddress address, @NotNull Set<?> scopes) {
    }

    private final PunishmentSelector selector = fake(PunishmentSelector.class, (name, args) -> switch (name) {
        case "selectionBuilder" -> new Selection().builder();
        case "getHistoricalPunishmentById" -> answer(this.history.stream()
                .filter(punishment -> punishment.id() == (long) args[0]).map(this::given).findFirst());
        case "selectionByApplicabilityBuilder" -> applicable((UUID) args[0], (NetworkAddress) args[1]);
        case "getActivePunishmentById" -> answer(active((long) args[0]));
        case "getActivePunishmentByIdAndType" -> answer(active((long) args[0]).filter(punishment -> punishment.getType() == args[1]));
        default -> throw new UnsupportedOperationException(name);
    });
    private final UserResolver users = fake(UserResolver.class, (name, args) -> switch (name) {
        case "lookupName" -> this.names.getOrDefault((UUID) args[0], () -> FUTURES.completedFuture(Optional.empty())).get();
        default -> throw new UnsupportedOperationException(name);
    });
    private final PunishmentRevoker revoker = fake(PunishmentRevoker.class, (name, args) -> switch (name) {
        case "revokeByIdAndType" -> revocation((long) args[0], (PunishmentType) args[1]);
        default -> throw new UnsupportedOperationException(name);
    });
    private final ScopeManager scopes = fake(ScopeManager.class, (name, args) -> switch (name) {
        case "scopesApplicableToCurrentServer" -> Set.of(this.global, this.here);
        default -> throw new UnsupportedOperationException(name);
    });
    final LibertyBans api = fake(LibertyBans.class, (name, args) -> switch (name) {
        case "getSelector" -> this.selector;
        case "getUserResolver" -> this.users;
        case "getRevoker" -> this.revoker;
        case "getScopeManager" -> this.scopes;
        default -> throw new UnsupportedOperationException(name);
    });

    private @NotNull Object answer(@NotNull Object value) {
        return this.trouble == null ? FUTURES.completedFuture(value) : this.trouble.get();
    }

    private static @NotNull ServerScope scope(@NotNull String scope) {
        return new ServerScope() {
            @Override
            @SuppressWarnings("deprecation")
            public boolean appliesTo(@NotNull String server) {
                throw new UnsupportedOperationException();
            }

            @Override
            public @NotNull String toString() {
                return scope;
            }
        };
    }

    /** Every punishment in history counts as one that applies to the login: LibertyBans decides that, not CraftLink. */
    private @NotNull SelectionByApplicabilityBuilder applicable(@NotNull UUID uuid, @NotNull NetworkAddress address) {
        SelectionPredicate<?>[] chosen = new SelectionPredicate<?>[2];
        boolean[] activeOnly = {true};
        SelectionByApplicabilityBuilder[] builder = new SelectionByApplicabilityBuilder[1];
        builder[0] = fake(SelectionByApplicabilityBuilder.class, (name, args) -> {
            switch (name) {
                case "types" -> chosen[0] = (SelectionPredicate<?>) args[0];
                case "scopes" -> chosen[1] = (SelectionPredicate<?>) args[0];
                case "selectActiveOnly" -> activeOnly[0] = (boolean) args[0];
                case "build" -> {
                    this.askedFor = new Applicable(uuid, address, chosen[1].acceptedValues());
                    return fake(SelectionByApplicability.class, (method, order) -> switch (method) {
                        case "getAllSpecificPunishments" -> answer(this.history.stream()
                                .filter(punishment -> !activeOnly[0] || this.active.contains(punishment.id()))
                                .filter(punishment -> chosen[0].acceptedValues().contains(punishment.type())).map(this::given).toList());
                        default -> throw new UnsupportedOperationException(method);
                    });
                }
                default -> throw new UnsupportedOperationException(name);
            }
            return builder[0];
        });
        return builder[0];
    }

    private @NotNull Punishment given(@NotNull FakePunishment punishment) {
        return punishment.home(this);
    }

    private @NotNull Optional<Punishment> active(long id) {
        return this.history.stream().filter(punishment -> punishment.id() == id && this.active.contains(id)).map(this::given).findFirst();
    }

    private @NotNull RevocationOrder revocation(long id, @NotNull PunishmentType type) {
        return fake(RevocationOrder.class, (name, args) -> switch (name) {
            case "enforcementOptionsBuilder" -> options();
            case "undoPunishment" -> write("revoke " + type.name(), id, (EnforcementOptions) args[0], () -> {
                boolean active = active(id).filter(punishment -> punishment.getType() == type).isPresent();
                if (active) {
                    this.active.remove(id);
                }
                return active;
            });
            default -> throw new UnsupportedOperationException(name);
        });
    }

    @NotNull CentralisedFuture<Object> enforce(@NotNull String name, long id, @NotNull EnforcementOptions options) {
        return write(name, id, options, () -> "ignored");
    }

    /** Changes a lifted one too, as LibertyBans does. */
    @SuppressWarnings("unchecked")
    @NotNull CentralisedFuture<Optional<Punishment>> modify(@NotNull FakePunishment old, @NotNull Consumer<PunishmentEditor> change) {
        FakePunishment[] changed = {old};
        List<String> set = new ArrayList<>();
        change.accept(fake(PunishmentEditor.class, (name, args) -> {
            set.add(name);
            changed[0] = switch (name) {
                case "setReason" -> changed[0].reason((String) args[0]);
                case "setEndDate" -> changed[0].end((Instant) args[0]);
                default -> throw new UnsupportedOperationException(name);
            };
            return null;
        }));
        return (CentralisedFuture<Optional<Punishment>>) (CentralisedFuture<?>) write("modify " + set, old.id(), null, () -> {
            this.history.replaceAll(punishment -> punishment.id() == old.id() ? changed[0] : punishment);
            return Optional.of(changed[0]);
        });
    }

    private @NotNull CentralisedFuture<Object> write(@NotNull String name, long id, @Nullable EnforcementOptions options,
                                                     @NotNull Supplier<Object> effect) {
        this.calls.add(name + " " + id + (options == null ? "" : " " + options.enforcement() + " " + options.broadcasting()));
        this.beforeWrite.run();
        Object answer = effect.get();
        this.afterWrite.run();
        Supplier<CentralisedFuture<Object>> after = this.troubleAfter.get(name.split(" ")[0]);
        return after == null ? FUTURES.completedFuture(answer) : after.get();
    }

    /** Unlike LibertyBans' own builder, it starts with nothing set, so a test sees what was left out. */
    static EnforcementOptions.@NotNull Builder options() {
        Object[] chosen = new Object[2];
        EnforcementOptions.Builder[] builder = new EnforcementOptions.Builder[1];
        builder[0] = fake(EnforcementOptions.Builder.class, (name, args) -> {
            switch (name) {
                case "enforcement" -> chosen[0] = args[0];
                case "broadcasting" -> chosen[1] = args[0];
                case "build" -> {
                    return fake(EnforcementOptions.class, (option, none) -> chosen[option.equals("enforcement") ? 0 : 1]);
                }
                default -> throw new UnsupportedOperationException(name);
            }
            return builder[0];
        });
        return builder[0];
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

        @Nullable Object call(@NotNull String name, @Nullable Object @NotNull [] args);
    }

    private static <T> @NotNull T fake(@NotNull Class<T> type, @NotNull Methods methods) {
        InvocationHandler handler = (proxy, method, args) -> method.isDefault()
                ? InvocationHandler.invokeDefault(proxy, method, args) : methods.call(method.getName(), args);
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }
}
