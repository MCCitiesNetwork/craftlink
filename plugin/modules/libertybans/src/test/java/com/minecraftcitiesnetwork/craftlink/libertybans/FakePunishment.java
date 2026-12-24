package com.minecraftcitiesnetwork.craftlink.libertybans;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import org.jetbrains.annotations.NotNull;
import space.arim.libertybans.api.ConsoleOperator;
import space.arim.libertybans.api.Operator;
import space.arim.libertybans.api.PlayerVictim;
import space.arim.libertybans.api.PunishmentType;
import space.arim.libertybans.api.Victim;
import space.arim.libertybans.api.punish.EnforcementOptions;
import space.arim.libertybans.api.punish.EscalationTrack;
import space.arim.libertybans.api.punish.Punishment;
import space.arim.libertybans.api.punish.PunishmentEditor;
import space.arim.libertybans.api.scope.ServerScope;
import space.arim.omnibus.util.concurrent.ReactionStage;

/** A punishment with details of the test's choosing. It can be read, but not enforced, undone or changed. */
record FakePunishment(long id, @NotNull PunishmentType type, @NotNull Victim victim, @NotNull Operator operator,
                      @NotNull Instant start, @NotNull Instant end) implements Punishment {

    static final UUID NOTCH = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");
    static final Instant START = Instant.ofEpochSecond(1798761600);
    static final String REASON = "Griefing";

    /** A permanent ban on Notch by the console. */
    static @NotNull FakePunishment ban(long id) {
        return new FakePunishment(id, PunishmentType.BAN, PlayerVictim.of(NOTCH), ConsoleOperator.INSTANCE, START,
                PERMANENT_END_DATE);
    }

    @NotNull FakePunishment type(@NotNull PunishmentType changed) {
        return new FakePunishment(this.id, changed, this.victim, this.operator, this.start, this.end);
    }

    @NotNull FakePunishment victim(@NotNull Victim changed) {
        return new FakePunishment(this.id, this.type, changed, this.operator, this.start, this.end);
    }

    @NotNull FakePunishment operator(@NotNull Operator changed) {
        return new FakePunishment(this.id, this.type, this.victim, changed, this.start, this.end);
    }

    @NotNull FakePunishment start(@NotNull Instant changed) {
        return new FakePunishment(this.id, this.type, this.victim, this.operator, changed, this.end);
    }

    @NotNull FakePunishment end(@NotNull Instant changed) {
        return new FakePunishment(this.id, this.type, this.victim, this.operator, this.start, changed);
    }

    @Override
    public long getIdentifier() {
        return this.id;
    }

    @Override
    public @NotNull PunishmentType getType() {
        return this.type;
    }

    @Override
    public @NotNull Victim getVictim() {
        return this.victim;
    }

    @Override
    public @NotNull Operator getOperator() {
        return this.operator;
    }

    @Override
    public @NotNull String getReason() {
        return REASON;
    }

    @Override
    public @NotNull Instant getStartDate() {
        return this.start;
    }

    @Override
    public @NotNull Instant getEndDate() {
        return this.end;
    }

    @Override
    public @NotNull Optional<EscalationTrack> getEscalationTrack() {
        return Optional.empty();
    }

    @Override
    public @NotNull ServerScope getScope() {
        throw new UnsupportedOperationException();
    }

    @Override
    public @NotNull ReactionStage<?> enforcePunishment(@NotNull EnforcementOptions options) {
        throw new UnsupportedOperationException();
    }

    @Override
    public @NotNull ReactionStage<Boolean> undoPunishment(@NotNull EnforcementOptions options) {
        throw new UnsupportedOperationException();
    }

    @Override
    public @NotNull ReactionStage<?> unenforcePunishment(@NotNull EnforcementOptions options) {
        throw new UnsupportedOperationException();
    }

    @Override
    public @NotNull ReactionStage<Optional<Punishment>> modifyPunishment(@NotNull Consumer<PunishmentEditor> editor) {
        throw new UnsupportedOperationException();
    }

    @Override
    public EnforcementOptions.@NotNull Builder enforcementOptionsBuilder() {
        throw new UnsupportedOperationException();
    }
}
