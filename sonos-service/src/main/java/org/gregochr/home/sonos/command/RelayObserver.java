package org.gregochr.home.sonos.command;

import java.util.List;
import java.util.Optional;

import org.gregochr.home.sonos.device.DeviceListener;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.Ending;
import org.gregochr.home.sonos.relay.RelayStation;
import org.gregochr.home.sonos.room.RelayDirectory;
import org.gregochr.home.sonos.room.RelayKey;
import org.gregochr.home.sonos.room.RelayUris;
import org.gregochr.home.sonos.room.RoomStates;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Watches the speakers' reports for the relay: which rooms held a relay address when first heard of (left by an
 * earlier run), and, for a relayed room, when it rebuffers and how its connection ended when it stops
 * (docs/STEP-11.md 3.5 and 3.7). It only takes notes: a listener must not block.
 */
final class RelayObserver implements DeviceListener {

    private static final Logger LOG = LoggerFactory.getLogger(RelayObserver.class);

    private final RelayDirectory directory;
    private final RelayPlays plays;
    private final RoomStates states;
    private final SonosTransport transport;

    RelayObserver(RelayDirectory directory, RelayPlays plays, RoomStates states, SonosTransport transport) {
        this.directory = directory;
        this.plays = plays;
        this.states = states;
        this.transport = transport;
    }

    @Override
    public void playerReport(PlayerId player, PlayerReport report) {
        RelayRoom room = plays.rooms().of(player);
        String uri = report.avTransportUri();
        if (uri != null) {
            boolean relay = RelayUris.favouriteId(uri).isPresent();
            RelayRoom.Intent intent = room.intent;
            // A first report of an address this service gave is not a left-over one.
            if (room.media == null && relay && (intent == null || !intent.relayed())) {
                room.leftOver = true;
            }
            room.media = uri;
            if (!relay) {
                room.leftOver = false;
            }
            plays.observed(player, uri);
        }
        TransportState now = report.transport();
        if (now != null) {
            if (room.firstTransport == null) {
                room.firstTransport = now;
            }
            TransportState before = room.transport;
            room.transport = now;
            if (now == TransportState.PLAYING) {
                room.paid();
            }
            RelayUris.key(room.media).ifPresent(key -> log(player, room, key, before, now));
        }
    }

    private void log(PlayerId player, RelayRoom relayed, RelayKey key, TransportState before, TransportState now) {
        boolean wasPlaying = before == TransportState.PLAYING;
        String room = states.catalogue().roomOf(player).map(entry -> entry.key().value()).orElse("-");
        if (wasPlaying && now == TransportState.TRANSITIONING) {
            LOG.info("A relayed room rebuffered room={}", room);
        } else if ((wasPlaying || before == TransportState.TRANSITIONING) && now != TransportState.PLAYING
                && now != TransportState.TRANSITIONING) {
            LOG.info("A relayed room stopped room={} state={} connection={}", room, now,
                connection(player, relayed, key));
        }
    }

    /** How the speaker's last connection to the station ended, or {@code open} if none has. */
    private String connection(PlayerId player, RelayRoom relayed, RelayKey key) {
        Optional<Player> speaker = transport.topology().flatMap(topology -> topology.player(player));
        RelayRoom.Given given = relayed.given;
        // A room on a replaced version is still on the station it was given, which the directory no longer serves.
        Optional<RelayStation> station = given != null && given.key().equals(key)
            ? Optional.of(given.station()) : directory.served(key);
        List<Ending> endings = station.map(RelayStation::endings).orElse(List.of());
        return speaker.flatMap(found -> endings.stream()
                .filter(ending -> ending.from().equals(found.address().getAddress()))
                .reduce((earlier, later) -> later))
            .map(ending -> ending.reason().name()).orElse("open");
    }

    @Override
    public void topologyChanged(Topology topology) {
        // Rooms are read from the topology when they are needed.
    }

    @Override
    public void favouritesChanged() {
        // The catalogue is read when it is needed.
    }

    @Override
    public void statusChanged(PlayerId player) {
        // Not about the relay.
    }

    @Override
    public void householdChanged() {
        // Not about the relay.
    }
}
