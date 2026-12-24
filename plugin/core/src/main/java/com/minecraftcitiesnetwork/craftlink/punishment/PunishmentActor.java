package com.minecraftcitiesnetwork.craftlink.punishment;

import java.util.Optional;
import org.jetbrains.annotations.NotNull;

/**
 * What a module can do to its source's punishments. Called on the CraftLink thread. An answer that
 * doesn't come within 5 seconds throws {@link PunishmentSource.Unavailable}, and the change may then
 * still happen: only reading again tells. A type is the source's own, so a deportation's is a mute.
 */
public interface PunishmentActor {

    /** The punishment, read now, when it is still in force. */
    @NotNull Optional<PunishmentRecord> active(long id, @NotNull PunishmentType type);

    /** Ends the punishment. Returns whether this call did: false when it wasn't in force. */
    boolean lift(long id, @NotNull PunishmentType type);

    /** Sets the named parts of a punishment in force, and returns it as it is now. Empty when it isn't in force. */
    @NotNull Optional<PunishmentRecord> change(long id, @NotNull Edit changes);
}
