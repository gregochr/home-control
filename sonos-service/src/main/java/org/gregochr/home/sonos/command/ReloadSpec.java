package org.gregochr.home.sonos.command;

import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.TransportState;

/**
 * Moves a room between a station and the relay (docs/STEP-11.md 3.1). The service queues it itself, on the
 * coordinator's queue. It sends nothing unless, under the coordinator's lock, a direct read still finds the
 * coordinator, the favourite and a transport state in {@code from}, and no room of the group has been commanded since
 * the stamp was taken. It never cancels a ramp.
 *
 * @param coordinator the group's coordinator when the reload was decided on
 * @param favourite which favourite, and the URI its station was learned from
 * @param relayUri the relay address to load, or null to load the favourite itself
 * @param from the transport states the reload may find
 * @param playIn the states of those after which the reload starts playing
 * @param unchanged the stamp of the group's command counts
 * @param windows told while the reload stops and starts the rooms
 * @param done told what became of it
 */
public record ReloadSpec(PlayerId coordinator, Target favourite, String relayUri, Set<TransportState> from,
                         Set<TransportState> playIn, BooleanSupplier unchanged, ReloadWindows windows,
                         Consumer<Result> done) implements SonosSpec {

    /** The client a reload is queued as. */
    public static final String CLIENT = "sonos-service";

    /**
     * Which favourite a reload is of.
     *
     * @param id the favourite's hashed id
     * @param alias the favourite's key
     * @param uri the favourite's own URI
     */
    public record Target(String id, String alias, String uri) {

        @Override
        public String toString() {
            return "Target[alias=" + alias + "]";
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
        /** A speaker call failed. */
        FAILED
    }

    /**
     * Copies the states.
     */
    public ReloadSpec {
        from = Set.copyOf(from);
        playIn = Set.copyOf(playIn);
    }

    /** Whether this reload moves the room onto the relay. */
    boolean toRelay() {
        return relayUri != null;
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
        return "ReloadSpec[favourite=" + favourite + ", toRelay=" + toRelay() + "]";
    }
}
