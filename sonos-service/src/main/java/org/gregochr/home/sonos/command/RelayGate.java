package org.gregochr.home.sonos.command;

import java.util.Collection;
import java.util.function.Supplier;

import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.RelayKey;

/**
 * The last check before a relay address is sent, made with the coordinator's lock held: once shutdown has begun
 * nothing more takes a room to the relay, and shutdown waits for a send already under way (docs/STEP-11.md 3.5).
 */
public interface RelayGate {

    /**
     * Sends a favourite's relay address, unless the relay has closed. The room is noted first, before anything that
     * can wait, so that shutdown's hand-back sees a send however long it takes (docs/STEP-11.md 3.5).
     *
     * @param coordinator the coordinator the address is sent to
     * @param key the favourite and the version of it the address names
     * @param open what to do while the relay is open, held open until it returns
     * @param closed what to do otherwise
     * @param <T> what either returns
     * @return the result
     */
    <T> T send(PlayerId coordinator, RelayKey key, Supplier<T> open, Supplier<T> closed);

    /**
     * Whether shutdown has begun. Lock-free: a move that was let in asks it again in its final checks, as shutdown
     * may have begun while it read the speaker.
     *
     * @return true once no more rooms are to be taken to the relay
     */
    boolean closed();

    /**
     * A room is about to be given a favourite's relay address: the favourite as it is now is kept, for as long as
     * rooms may hold that address.
     *
     * @param favouriteId the favourite's hashed id
     * @param alias the favourite's key
     * @param favourite the favourite as the browse lists it
     */
    void took(String favouriteId, String alias, Favourite favourite);

    /**
     * A station was loaded by its number, under a title that later loads of it keep.
     *
     * @param players the group that was given it
     * @param station the station as it was loaded, or null if it was something else
     */
    default void tuned(Collection<PlayerId> players, Favourite station) {
        // With no relay nothing is ever loaded again.
    }

    /**
     * A station that is loaded again under the title the player was given it with.
     *
     * @param coordinator the player that leads the group
     * @param station the station as it would be loaded
     * @return the station to load
     */
    default Favourite titled(PlayerId coordinator, Favourite station) {
        return station;
    }

    /**
     * A load of this coordinator is about to be sent: the next moment in the one order, which is the load's stamp.
     *
     * @param coordinator the player
     * @param target the address loaded
     * @return the stamp
     */
    default Mark loading(PlayerId coordinator, String target) {
        return new Mark(0, 0);
    }

    /** A play of our own is about to go out; {@code target} is the address it loads, or null. */
    default void begin(PlayerId coordinator, String target) {
        // Only the relay keeps what it saw.
    }

    /** The relay's address is about to be sent: the load's stamp. */
    default void stamp(PlayerId coordinator) {
        // Only the relay keeps stamps.
    }

    /** The stamp just taken was of a load that never went out. */
    default void unstamp(PlayerId coordinator) {
        // Only the relay keeps stamps.
    }

    /** The load has ended; {@code took} is whether the speaker holds what was loaded. */
    default void ended(PlayerId coordinator, boolean took) {
        // Only the relay keeps what it saw.
    }

    /** As {@link #ended}, saying whether the load asked for a Play: one that did not stops nothing that was playing. */
    default void ended(PlayerId coordinator, boolean took, boolean played) {
        ended(coordinator, took);
    }

    /** The coordinator was read directly, and held {@code uri} in this state. */
    default void found(PlayerId coordinator, TransportState state, String uri) {
        // Only the relay keeps what it saw.
    }

    /** Whether the coordinator has been seen playing or paused since. */
    default boolean seenSince(PlayerId coordinator, Mark since) {
        return false;
    }

    /**
     * Whether the last intent for the coordinator's room is silence: a move then loads without playing.
     *
     * @param coordinator the coordinator
     * @return true if it is
     */
    default boolean silent(PlayerId coordinator) {
        return false;
    }
}
