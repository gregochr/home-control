package org.gregochr.home.sonos.command;

import java.net.InetAddress;
import java.util.Set;

import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.relay.RelayStation;

/**
 * Whose connections are a room's: a relayed stream is fetched by any speaker of the coordinator's group, a bonded
 * player of a stereo pair as well as the coordinator.
 *
 * @param mine the addresses of the group's speakers
 * @param household the addresses of every known speaker
 */
record RoomSpeakers(Set<InetAddress> mine, Set<InetAddress> household) {

    static RoomSpeakers of(SonosTransport transport, PlayerId coordinator) {
        return transport.topology()
            .map(topology -> new RoomSpeakers(topology.speakersWith(coordinator), topology.speakers()))
            .orElseGet(() -> new RoomSpeakers(Set.of(), Set.of()));
    }

    /** Whether a listener from the address may be the room's: one of its speakers, or of no known speaker. */
    boolean mayBe(InetAddress from) {
        return mine.contains(from) || !household.contains(from);
    }

    /**
     * Whether the room is on the station now. A listener from an address of no known speaker may be the room's, so it
     * counts: a room that plays is not to look cut off for want of knowing who is listening.
     */
    boolean on(RelayStation station) {
        return station.listeningFrom().stream()
            .anyMatch(from -> mine.contains(from) || !household.contains(from));
    }

    @Override
    public String toString() {
        return "RoomSpeakers[" + mine.size() + "]";
    }
}
