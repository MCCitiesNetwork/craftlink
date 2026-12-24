package com.minecraftcitiesnetwork.craftlink.libertybans;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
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

/**
 * A punishment with details of the test's choosing. One that {@link FakeLibertyBans} gave out can be
 * enforced, unenforced and changed there.
 *
 * @param home who gave it out, or null when nobody did
 */
record FakePunishment(long id, @NotNull PunishmentType type, @NotNull Victim victim, @NotNull Operator operator,
                      @NotNull Instant start, @NotNull Instant end, @NotNull String reason,
                      @Nullable FakeLibertyBans home) implements Punishment {

    static final UUID NOTCH = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");
    static final Instant START = Instant.ofEpochSecond(1798761600);
    static final String REASON = "Griefing";

    /** A permanent ban on Notch by the console. */
    static @NotNull FakePunishment ban(long id) {
        return new FakePunishment(id, PunishmentType.BAN, PlayerVictim.of(NOTCH), ConsoleOperator.INSTANCE, START,
                PERMANENT_END_DATE, REASON, null);
    }

    @NotNull FakePunishment type(@NotNull PunishmentType changed) {
        return new FakePunishment(this.id, changed, this.victim, this.operator, this.start, this.end, this.reason, this.home);
    }

    @NotNull FakePunishment victim(@NotNull Victim changed) {
        return new FakePunishment(this.id, this.type, changed, this.operator, this.start, this.end, this.reason, this.home);
    }

    @NotNull FakePunishment operator(@NotNull Operator changed) {
        return new FakePunishment(this.id, this.type, this.victim, changed, this.start, this.end, this.reason, this.home);
    }

    @NotNull FakePunishment start(@NotNull Instant changed) {
        return new FakePunishment(this.id, this.type, this.victim, this.operator, changed, this.end, this.reason, this.home);
    }

    @NotNull FakePunishment end(@NotNull Instant changed) {
        return new FakePunishment(this.id, this.type, this.victim, this.operator, this.start, changed, this.reason, this.home);
    }

    @NotNull FakePunishment reason(@NotNull String changed) {
        return new FakePunishment(this.id, this.type, this.victim, this.operator, this.start, this.end, changed, this.home);
    }

    @NotNull FakePunishment home(@NotNull FakeLibertyBans changed) {
        return new FakePunishment(this.id, this.type, this.victim, this.operator, this.start, this.end, this.reason, changed);
    }

    private @NotNull FakeLibertyBans requireHome() {
        if (this.home == null) {
            throw new UnsupportedOperationException();
        }
        return this.home;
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
        return this.reason;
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
        return requireHome().enforce("enforce", this.id, options);
    }

    @Override
    public @NotNull ReactionStage<Boolean> undoPunishment(@NotNull EnforcementOptions options) {
        throw new UnsupportedOperationException();
    }

    @Override
    public @NotNull ReactionStage<?> unenforcePunishment(@NotNull EnforcementOptions options) {
        return requireHome().enforce("unenforce", this.id, options);
    }

    @Override
    public @NotNull ReactionStage<Optional<Punishment>> modifyPunishment(@NotNull Consumer<PunishmentEditor> editor) {
        return requireHome().modify(this, editor);
    }

    @Override
    public EnforcementOptions.@NotNull Builder enforcementOptionsBuilder() {
        return FakeLibertyBans.options();
    }
}
