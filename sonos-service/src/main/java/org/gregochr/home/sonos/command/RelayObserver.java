package org.gregochr.home.sonos.command;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.gregochr.home.sonos.device.DeviceListener;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.Ending;
import org.gregochr.home.sonos.room.RelayDirectory;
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
    private final Map<PlayerId, TransportState> firstTransport = new ConcurrentHashMap<>();
    private final Map<PlayerId, String> loaded = new ConcurrentHashMap<>();
    private final Map<PlayerId, TransportState> last = new ConcurrentHashMap<>();
    private final Set<PlayerId> leftOver = ConcurrentHashMap.newKeySet();

    RelayObserver(RelayDirectory directory, RelayPlays plays, RoomStates states, SonosTransport transport) {
        this.directory = directory;
        this.plays = plays;
        this.states = states;
        this.transport = transport;
    }

    /** The transport state the player last reported, or null. */
    TransportState transportOf(PlayerId player) {
        return last.get(player);
    }

    /** What the player last reported it is loaded with, a relay address as it is, or null. */
    String mediaOf(PlayerId player) {
        return loaded.get(player);
    }

    /** The players that held a relay address when first heard of, and have not been dealt with. */
    Set<PlayerId> leftOver() {
        return Set.copyOf(leftOver);
    }

    /** A left-over relay address has been dealt with. */
    void cleared(PlayerId player) {
        leftOver.remove(player);
    }

    /** Whether the player was playing when first heard of. */
    boolean firstPlaying(PlayerId player) {
        return firstTransport.get(player) == TransportState.PLAYING;
    }

    @Override
    public void playerReport(PlayerId player, PlayerReport report) {
        String uri = report.avTransportUri();
        if (uri != null) {
            // A first report of an address this service gave is not a left-over one.
            if (loaded.put(player, uri) == null && RelayUris.favouriteId(uri).isPresent()
                    && plays.intent(player).filter(RelayPlays.Intent::relayed).isEmpty()) {
                leftOver.add(player);
            }
            if (RelayUris.favouriteId(uri).isEmpty()) {
                leftOver.remove(player);
            }
            plays.observed(player, uri);
        }
        TransportState now = report.transport();
        if (now != null) {
            firstTransport.putIfAbsent(player, now);
            TransportState before = last.put(player, now);
            RelayUris.favouriteId(loaded.get(player)).ifPresent(favourite -> log(player, favourite, before, now));
        }
    }

    private void log(PlayerId player, String favouriteId, TransportState before, TransportState now) {
        boolean wasPlaying = before == TransportState.PLAYING;
        String room = states.catalogue().roomOf(player).map(entry -> entry.key().value()).orElse("-");
        if (wasPlaying && now == TransportState.TRANSITIONING) {
            LOG.info("A relayed room rebuffered room={}", room);
        } else if ((wasPlaying || before == TransportState.TRANSITIONING) && now != TransportState.PLAYING
                && now != TransportState.TRANSITIONING) {
            LOG.info("A relayed room stopped room={} state={} connection={}", room, now,
                connection(player, favouriteId));
        }
    }

    /** How the speaker's last connection to the station ended, or {@code open} if none has. */
    private String connection(PlayerId player, String favouriteId) {
        Optional<Player> speaker = transport.topology().flatMap(topology -> topology.player(player));
        List<Ending> endings = directory.station(favouriteId).map(station -> station.endings()).orElse(List.of());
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
