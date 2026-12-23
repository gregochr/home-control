package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;

import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.RelayStation;
import org.gregochr.home.sonos.relay.Verdict;
import org.gregochr.home.sonos.room.RelayDirectory;
import org.gregochr.home.sonos.room.RelayUris;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Never worse than today (docs/STEP-11.md 3.5): a room on the relay goes back to its station when there is no good
 * audio for 10 s, after 3 failed joins, when the station is unsuitable or unknown, and when its speaker never
 * connected.
 */
final class RelayFallbacks {

    /** The silence after which a relayed room is moved back. */
    static final Duration SILENCE_MOST = Duration.ofSeconds(10);
    /** The failed joins within ten minutes after which a station is unsuitable. */
    static final int JOINS_MOST = 3;

    private static final Logger LOG = LoggerFactory.getLogger(RelayFallbacks.class);
    private static final Set<TransportState> HEARD = Set.of(TransportState.PLAYING, TransportState.TRANSITIONING);
    /** A speaker that could not connect may already show it has stopped. */
    private static final Set<TransportState> TRIED =
        Set.of(TransportState.PLAYING, TransportState.TRANSITIONING, TransportState.STOPPED);

    private final RelayDirectory directory;
    private final RelayPlays plays;
    private final RelayReloads reloads;
    private final CommandCounts counts;
    private final RelayObserver observer;
    private final SonosTransport transport;

    RelayFallbacks(RelayDirectory directory, RelayPlays plays, RelayReloads reloads, CommandCounts counts,
                   RelayObserver observer, SonosTransport transport) {
        this.directory = directory;
        this.plays = plays;
        this.reloads = reloads;
        this.counts = counts;
        this.observer = observer;
        this.transport = transport;
    }

    /** Checks that speakers connected. */
    void checkConnections() {
        plays.dueChecks().forEach(check -> {
            Optional<Player> speaker = transport.topology()
                .flatMap(topology -> topology.player(check.coordinator()));
            if (speaker.isEmpty()) {
                return;
            }
            if (check.station().connectedSince(speaker.get().address().getAddress(), check.since())) {
                directory.connected();
                return;
            }
            if (directory.missed()) {
                LOG.warn("No speaker can connect to the relay (is its port open in the firewall?): radio plays "
                    + "directly for an hour");
            }
            reloads.target(check.favouriteId()).ifPresent(favourite -> reloads.send(check.coordinator(), favourite,
                RelayReloads.Move.toStation(TRIED, TRIED), check.unchanged(), result -> { }));
        });
    }

    /** Looks at a coordinator, and moves it off the relay if its station has failed. */
    void watch(PlayerId coordinator) {
        TransportState now = observer.transportOf(coordinator);
        Optional<String> favouriteId = now != null && HEARD.contains(now)
            ? RelayUris.favouriteId(observer.mediaOf(coordinator)) : Optional.empty();
        if (favouriteId.isEmpty() || reloads.busy(coordinator) || !failed(favouriteId.get())) {
            return;
        }
        reloads.target(favouriteId.get()).ifPresent(favourite -> reloads.send(coordinator, favourite,
            RelayReloads.Move.toStation(HEARD, HEARD), counts.unchanged(coordinator), result -> { }));
    }

    /** Whether the station is no good, leaving it alone for a time if so. */
    private boolean failed(String favouriteId) {
        Optional<RelayStation> station = directory.station(favouriteId);
        if (station.isEmpty()) {
            return true;
        }
        RelayStation found = station.get();
        if (found.verdict() == Verdict.UNSUITABLE || found.failedJoins() >= JOINS_MOST) {
            directory.unsuitable(favouriteId);
            return true;
        }
        if (found.silence().compareTo(SILENCE_MOST) >= 0) {
            directory.noAudio(favouriteId);
            return true;
        }
        return false;
    }

    /** Whether the service has begun to stop. */
    boolean closed() {
        return plays.closed();
    }
}
