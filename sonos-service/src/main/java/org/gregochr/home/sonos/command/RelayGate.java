package org.gregochr.home.sonos.command;

import java.util.function.Supplier;

import org.gregochr.home.sonos.relay.RelayStation;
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

    /** A load that certainly never reached the speaker: no load went out. */
    @FunctionalInterface
    interface Undelivered {

        /**
         * The load certainly never reached the speaker.
         *
         * @param musicMissing whether it was a load of our own to bring music back, which the room is still without;
         *     else nothing about the room has changed, and what was owed before it stands
         */
        void load(boolean musicMissing);
    }

    /**
     * For a load that owes nothing.
     *
     * @return told the same, and does nothing with it
     */
    default Undelivered unarmed() {
        return missing -> { };
    }

    /**
     * A load that should play is going out: the room is owed its music until audio is seen to reach it.
     *
     * @param coordinator the coordinator
     * @param key the favourite and its version
     * @param collected whether it is a debt's own try
     * @return told if the load certainly never reached the speaker
     */
    default Undelivered arm(PlayerId coordinator, RelayKey key, boolean collected) {
        return missing -> { };
    }

    /** A relay address is about to be sent to the coordinator: its connection is to be checked. */
    default void checking(PlayerId coordinator, RelayKey key, RelayStation station, long since) {
        // Only the relay checks.
    }

    /** The load ended with the coordinator on the relay. */
    default void checked(PlayerId coordinator) {
        // Only the relay checks.
    }

    /** The load ended without the coordinator on the relay. */
    default void unchecked(PlayerId coordinator) {
        // Only the relay checks.
    }
}
