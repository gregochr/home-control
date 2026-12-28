package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.RampEffect;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.sonos.room.SonosKinds;

/**
 * Playing a favourite, a stream or a music service's item on a room, optionally on a set of rooms at a volume
 * (docs/PLAN.md section 5.4a).
 * It has no family, so nothing supersedes it and it supersedes nothing; it acts through the grouping, and through
 * the volume when a volume is given; it goes stale after 5 s like any relative command.
 */
public sealed interface PlaySpec extends SonosSpec permits FavouriteSpec, StreamSpec, ItemSpec {

    /**
     * The room keys the group should be, besides this room; null to keep the current grouping.
     *
     * @return the keys, in the order the caller gave them, or null
     */
    List<String> members();

    /**
     * The volume to set on every room of the group before audio starts, or null to leave volumes alone.
     *
     * @return 0 to 100, or null
     */
    Integer volume();

    /**
     * What the relay knows the play by: a favourite's hashed id, a station's number, or null for a play that is never
     * relayed.
     *
     * @return it, or null
     */
    default String relayId() {
        return null;
    }

    /**
     * The key of the favourite played, or null.
     *
     * @return it, or null
     */
    default String alias() {
        return null;
    }

    /**
     * Tells whether the command writes anything before it plays: a regroup or a volume.
     *
     * @return true if it needs the topology write lock
     */
    default boolean writesFirst() {
        return members() != null || volume() != null;
    }

    /** A play that sets a volume writes the room's, so it ends a ramp on the room when accepted; with none, no. */
    @Override
    default RampEffect onRamp(CommandFamily ramping) {
        return volume() == null ? RampEffect.NONE : new RampEffect.Cancel(CancelReason.OVERRIDDEN);
    }

    @Override
    default Set<CommandFamily> dependsOn() {
        return volume() == null ? Set.of(SonosKinds.GROUPING) : Set.of(SonosKinds.GROUPING, SonosKinds.VOLUME);
    }

    @Override
    default Optional<Duration> staleAfter() {
        return Optional.of(RELATIVE_LIMIT);
    }
}
