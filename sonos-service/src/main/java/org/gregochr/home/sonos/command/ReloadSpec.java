package org.gregochr.home.sonos.command;

import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.room.RelayKey;
import org.gregochr.home.sonos.device.TransportState;

/**
 * Moves a room between a station and the relay (docs/STEP-11.md 3.1). The service queues it itself, on the
 * coordinator's queue. It sends nothing unless, under the coordinator's lock, a direct read still finds the
 * coordinator, the favourite and a transport state the move allows, and no room of the group has been commanded since
 * the stamp was taken. It never cancels a ramp.
 *
 * @param coordinator the group's coordinator when the reload was decided on
 * @param favourite which favourite
 * @param move where the room goes and in which states
 * @param unchanged the stamp of the group's command counts
 * @param windows told while the reload stops and starts the rooms
 * @param gate asked before a relay address is sent
 * @param done told what became of it, before the gate is let go
 * @param recovery for a reload that gives a room its music again, what says whether it still may; null for a move to
 *     the relay, which the stamp of the command counts guards
 */
public record ReloadSpec(PlayerId coordinator, Target favourite, Move move, BooleanSupplier unchanged,
                         ReloadWindows windows, RelayGate gate, Done done,
                         Recovery recovery) implements SonosSpec {

    /** A reload that is no recovery: a move to the relay, or shutdown's hand-back of a room that plays. */
    public ReloadSpec(PlayerId coordinator, Target favourite, Move move, BooleanSupplier unchanged,
                      ReloadWindows windows, RelayGate gate, Done done) {
        this(coordinator, favourite, move, unchanged, windows, gate, done, null);
    }

    /** The client a reload is queued as. */
    public static final String CLIENT = "sonos-service";

    /** Told how a reload goes. */
    public interface Done extends Consumer<Result> {

        /** The reload has begun to run: {@link #accept} is now certain to follow. */
        default void started() {
            // Most callers only want to know how it ended.
        }
    }

    /**
     * Which favourite a reload is of.
     *
     * @param key the favourite and the version of it that the relay address moved from or to names; for an earlier
     *     run's address that need not be the version of {@code uri}
     * @param alias the favourite's key, or null
     * @param uri the favourite's own URI, or null if it is no longer known: the room is then only cleared
     * @param copy the favourite as it was when the relay took the room, or null
     */
    public record Target(RelayKey key, String alias, String uri, Favourite copy) {

        /**
         * A favourite as it is listed: the version is that of its URI.
         *
         * @param id the favourite's hashed id
         * @param alias the favourite's key, or null
         * @param uri the favourite's own URI
         * @param copy the favourite, or null
         */
        public Target(String id, String alias, String uri, Favourite copy) {
            this(RelayKey.of(id, Objects.toString(uri, "")), alias, uri, copy);
        }

        /**
         * The favourite's hashed id.
         *
         * @return the id
         */
        public String id() {
            return key.favouriteId();
        }

        @Override
        public String toString() {
            return "Target[alias=" + alias + "]";
        }
    }

    /**
     * Where a reload goes and in which states it may act.
     *
     * @param relayUri the relay address to load, or null to load the favourite itself
     * @param from the transport states the reload may find
     * @param playIn the states of those after which the reload starts playing
     * @param resume whether it starts again a room this service left stopped: the room may then hold either the
     *     favourite or its relay address
     * @param only the one address the speaker must be read to hold, or null: any other is a person's choice
     * @param still asked after that read, or null; false sends nothing
     */
    public record Move(String relayUri, Set<TransportState> from, Set<TransportState> playIn, boolean resume,
                       String only, BooleanSupplier still) {

        /**
         * Copies the states.
         */
        public Move {
            from = Set.copyOf(from);
            playIn = Set.copyOf(playIn);
        }

        Move(String relayUri, Set<TransportState> from, Set<TransportState> playIn, boolean resume) {
            this(relayUri, from, playIn, resume, null, null);
        }

        static Move toRelay(String relayUri, Set<TransportState> from) {
            return new Move(relayUri, from, from, false);
        }

        static Move toStation(Set<TransportState> from, Set<TransportState> playIn) {
            return new Move(null, from, playIn, false);
        }

        /** This move, sent only while the condition holds as the speaker is read. */
        Move whileStill(BooleanSupplier condition) {
            return new Move(relayUri, from, playIn, resume, only, condition);
        }

        /** Whether this moves the room onto the relay. */
        boolean relayed() {
            return relayUri != null;
        }

        @Override
        public String toString() {
            return "Move[toRelay=" + relayed() + ", from=" + from + ", playIn=" + playIn + "]";
        }
    }

    /** What became of a reload. */
    public enum Result {
        /** The speaker was given the new address. */
        SENT,
        /** The guard did not hold, so nothing was sent. */
        SKIPPED,
        /** A ramp covers the group, so nothing was sent; try again when it ends. */
        RAMP,
        /** A speaker call failed, and the speaker was left as it was. */
        FAILED,
        /** A speaker call failed, but the speaker holds the new address or its station. */
        FELL_BACK,
        /** A speaker call failed, and the room is left stopped: it is owed its music. */
        OWED,
        /** The room no longer holds what the reload moves it from, so there is nothing left to do. */
        MOVED_ON,
        /** Nothing was sent: the room was found, read directly, to need nothing. */
        HEARD,
        /** Nothing was sent: a play, pause or stop is still to run, so the recovery is asked again later. */
        WAIT
    }
    @Override
    public String name() {
        return "reload";
    }

    @Override
    public boolean settlesOnApply() {
        return true;
    }

    @Override
    public String toString() {
        return "ReloadSpec[favourite=" + favourite + ", " + move + "]";
    }
}
