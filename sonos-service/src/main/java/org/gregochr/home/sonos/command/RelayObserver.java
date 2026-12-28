package org.gregochr.home.sonos.command;

import java.net.InetAddress;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.gregochr.home.sonos.device.DeviceListener;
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
            boolean ours = intent != null && intent.relayed();
            directory.titles().reported(player, room.media, uri, ours);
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
            transportReported(player, room, now);
        }
    }

    @Override
    public void topologyChanged(Topology topology) {
        // Rooms are read from the topology when they are needed; a load's title follows the players of its group.
        directory.titles().grouped(topology);
    }

    @Override
    public void statusChanged(PlayerId player) {
        if (!transport.status(player).online()) {
            plays.rooms().of(player).speaker.unknown();
        }
    }

    private void transportReported(PlayerId player, RelayRoom room, TransportState now) {
        TransportState before = room.transport;
        room.transport = now;
        // A report of what our load replaces says nothing of the load.
        Mark at = plays.mark();
        SpeakerHistory.Change change = room.speaker.observed(now, at, room.media);
        if (change == SpeakerHistory.Change.STALE) {
            return;
        }
        plays.rooms().notes.heard(player, now, change, at);
        boolean seen = now == TransportState.PLAYING || now == TransportState.PAUSED;
        RelayUris.key(room.media).ifPresent(key -> {
            if (seen) {
                room.heard(key, plays.mark());
                // Its own station plays again: a debt of another's is left for a room that takes it over.
                RelayRoom.Owed owed = room.owed;
                if (owed != null && owed.key().equals(key)) {
                    room.paid();
                }
            }
            log(player, room, key, before, now);
        });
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

    /** How the last connection of the room's speakers to the station ended, or {@code open} if none has. */
    private String connection(PlayerId player, RelayRoom relayed, RelayKey key) {
        Set<InetAddress> speakers = RoomSpeakers.of(transport, player).mine();
        // A room on a replaced version is still on the station it was given, which the directory no longer serves.
        Optional<RelayStation> station = relayed.stationGivenFor(key).or(() -> directory.served(key));
        List<Ending> endings = station.map(RelayStation::endings).orElse(List.of());
        return endings.stream().filter(ending -> speakers.contains(ending.from()))
            .reduce((earlier, later) -> later)
            .map(ending -> ending.reason().name()).orElse("open");
    }
}
