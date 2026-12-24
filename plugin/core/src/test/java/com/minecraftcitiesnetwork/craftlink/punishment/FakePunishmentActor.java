package com.minecraftcitiesnetwork.craftlink.punishment;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeoutException;
import org.jetbrains.annotations.NotNull;

/** Lifts and changes the punishments of a {@link FakePunishmentSource}. */
final class FakePunishmentActor implements PunishmentActor {

    /** Every lift and change asked for, in order. */
    final List<String> writes = new ArrayList<>();
    /** Runs before each read, before each write takes effect, and before a write's answer is given; each may throw. */
    Runnable beforeRead = () -> { };
    Runnable beforeWrite = () -> { };
    Runnable afterWrite = () -> { };
    private final FakePunishmentSource source;

    FakePunishmentActor(@NotNull FakePunishmentSource source) {
        this.source = source;
    }

    /** Throws as a source that doesn't answer in time. */
    static void noAnswer() {
        throw new PunishmentSource.Unavailable("LibertyBans didn't answer in time", new TimeoutException());
    }

    @Override
    public @NotNull Optional<PunishmentRecord> active(long id, @NotNull PunishmentType type) {
        this.beforeRead.run();
        return record(id).filter(record -> record.type() == type);
    }

    @Override
    public boolean lift(long id, @NotNull PunishmentType type) {
        this.writes.add("lift " + type + " " + id);
        this.beforeWrite.run();
        boolean lifted = record(id).filter(record -> record.type() == type).isPresent();
        if (lifted) {
            this.source.activeIds.remove(id);
        }
        this.afterWrite.run();
        return lifted;
    }

    @Override
    public @NotNull Optional<PunishmentRecord> change(long id, @NotNull Edit changes) {
        this.writes.add("change " + id);
        this.beforeWrite.run();
        Optional<PunishmentRecord> changed = record(id).map(old -> FakePunishmentSource.record(id, old.type(), old.player(),
                changes.reason() == null ? old.reason() : changes.reason(), old.startedAt(),
                changes.end() == null ? old.endsAt() : changes.end().at()));
        changed.ifPresent(record -> this.source.history.replaceAll(old -> old.id() == id ? record : old));
        this.afterWrite.run();
        return changed;
    }

    private @NotNull Optional<PunishmentRecord> record(long id) {
        return this.source.history.stream().filter(record -> record.id() == id && this.source.activeIds.contains(id)).findFirst();
    }
}
