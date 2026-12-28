package org.gregochr.home.sonos.command;

import java.util.function.Supplier;

import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.PlayerId;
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
     * A load of this coordinator is about to be sent: the next moment in the one order, which is the load's stamp.
     *
     * @param coordinator the player
     * @param relayed whether the relay's address is being loaded
     * @return the stamp
     */
    default Mark loading(PlayerId coordinator, boolean relayed) {
        return new Mark(0, 0);
    }

    /** The coordinator was found, read directly, playing. */
    default void found(PlayerId coordinator) {
        // Only the relay keeps what it saw.
    }

    /** Whether the coordinator has been seen playing or paused since. */
    default boolean seenSince(PlayerId coordinator, Mark since) {
        return false;
    }
}
