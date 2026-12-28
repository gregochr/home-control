package org.gregochr.home.sonos.command;

import java.util.Set;
import java.util.function.BooleanSupplier;

import org.gregochr.home.sonos.device.PlayerId;

/**
 * A stamp of the commands a group had been given. As a {@link BooleanSupplier} it says whether the group is as it was:
 * the same players, none of them commanded since. It also says, more narrowly, whether its holder has since been told what
 * it is to play: a ramp or a grouping command says nothing of that.
 */
public interface Claim extends BooleanSupplier {

    /** Whether the player that holds it has since been told nothing about what to play. */
    default boolean unsaid() {
        return getAsBoolean();
    }

    /** The players of the group when it was stamped. */
    default Set<PlayerId> group() {
        return Set.of();
    }

    /**
     * The same claim for a player that leads a group now: as it is from now, told nothing since the first stamp.
     *
     * @param player the coordinator
     * @return the claim
     */
    default Claim heldBy(PlayerId player) {
        return this;
    }
}
