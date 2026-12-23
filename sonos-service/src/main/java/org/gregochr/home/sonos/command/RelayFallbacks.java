package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;

import org.gregochr.home.sonos.device.Group;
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
 * connected; and a room this service left stopped is started again.
 */
final class RelayFallbacks {

    /** The silence after which a relayed room is moved back. */
    static final Duration SILENCE_MOST = Duration.ofSeconds(10);
    /** The failed joins within ten minutes after which a station is unsuitable. */
    static final int JOINS_MOST = 3;
    /** The most tries at starting a room again. */
    static final int OWED_TRIES = 5;

    private static final Logger LOG = LoggerFactory.getLogger(RelayFallbacks.class);
    private static final Set<TransportState> HEARD = Set.of(TransportState.PLAYING, TransportState.TRANSITIONING);
    private static final Set<TransportState> SILENT = Set.of(TransportState.PAUSED, TransportState.STOPPED);
    private static final Set<TransportState> STOPPED = Set.of(TransportState.STOPPED);
    private static final Set<TransportState> ANY = Set.of(TransportState.values());
    /** A speaker that could not connect may already show it has stopped. */
    private static final Set<TransportState> TRIED =
        Set.of(TransportState.PLAYING, TransportState.TRANSITIONING, TransportState.STOPPED);

    private final RelayDirectory directory;
    private final RelayPlays plays;
    private final RelayReloads reloads;
    private final CommandCounts counts;
    private final SonosTransport transport;

    RelayFallbacks(RelayDirectory directory, RelayPlays plays, RelayReloads reloads, CommandCounts counts,
                   SonosTransport transport) {
        this.directory = directory;
        this.plays = plays;
        this.reloads = reloads;
        this.counts = counts;
        this.transport = transport;
    }

    /** Checks that speakers connected. */
    void checkConnections() {
        plays.rooms().all().forEach(this::checkConnection);
    }

    /**
     * A check stays until the speaker connects, the room holds something else, or the station has been sent back to
     * it. A command since it was made only takes away the right to start a stopped room.
     */
    private void checkConnection(PlayerId coordinator, RelayRoom room) {
        RelayRoom.Check check = room.check;
        if (check == null || !check.due().hasPassed()) {
            return;
        }
        if (ended(coordinator, check)) {
            room.swapCheck(check, null);
            return;
        }
        if (!check.counted()) {
            plays.miss();
            RelayRoom.Check counted = check.missed();
            room.swapCheck(check, counted);
            check = counted;
        }
        if (reloads.ready(coordinator)) {
            sendBack(coordinator, room, check);
        }
    }

    /** Whether there is nothing left to check: the speaker connected, or it coordinates no group now. */
    private boolean ended(PlayerId coordinator, RelayRoom.Check check) {
        Optional<Player> speaker = transport.topology().flatMap(topology -> topology.player(coordinator));
        boolean coordinates = transport.topology().flatMap(topology -> topology.groupOf(coordinator))
            .map(Group::coordinator).filter(coordinator::equals).isPresent();
        if (speaker.isEmpty() || !coordinates) {
            return true;
        }
        if (!check.station().connectedSince(speaker.get().address().getAddress(), check.since())) {
            return false;
        }
        directory.connected();
        return true;
    }

    private void sendBack(PlayerId coordinator, RelayRoom room, RelayRoom.Check due) {
        RelayRoom.Check current = due;
        if (!due.unchanged().getAsBoolean()) {
            current = due.restamp(counts.unchanged(coordinator));
            room.swapCheck(due, current);
        }
        RelayRoom.Check sent = current;
        ReloadSpec.Move move = sent.restamped() ? ReloadSpec.Move.toStation(ANY, HEARD)
            : ReloadSpec.Move.toStation(ANY, TRIED);
        reloads.send(coordinator, reloads.stationTarget(sent.favouriteId()), move, sent.unchanged(), result -> {
            if (result == ReloadSpec.Result.SENT || result == ReloadSpec.Result.MOVED_ON
                    || result == ReloadSpec.Result.OWED) {
                room.swapCheck(sent, null);
            }
        });
    }

    /** Looks at a coordinator: starts it again if owed, else moves it off the relay if its station has failed. */
    void watch(PlayerId coordinator) {
        RelayRoom room = plays.rooms().of(coordinator);
        if (owed(coordinator, room)) {
            return;
        }
        TransportState now = room.transport;
        Optional<String> favouriteId = RelayUris.favouriteId(room.media);
        if (now == null || favouriteId.isEmpty() || !reloads.ready(coordinator)) {
            return;
        }
        if (HEARD.contains(now) && failed(favouriteId.get())) {
            back(coordinator, favouriteId.get(), ReloadSpec.Move.toStation(HEARD, HEARD));
        } else if (SILENT.contains(now) && !directory.servable(favouriteId.get())) {
            // Nothing will serve this address when the room is started: give it the favourite's own, silently.
            back(coordinator, favouriteId.get(), ReloadSpec.Move.toStation(SILENT, Set.of()));
        }
    }

    private void back(PlayerId coordinator, String favouriteId, ReloadSpec.Move move) {
        reloads.send(coordinator, reloads.stationTarget(favouriteId), move, counts.unchanged(coordinator),
            result -> { });
    }

    /** Starts a room that was left stopped, unless anyone has commanded it since. */
    private boolean owed(PlayerId coordinator, RelayRoom room) {
        RelayRoom.Owed owed = room.owed;
        if (owed == null) {
            return false;
        }
        if (!owed.unchanged().getAsBoolean()) {
            room.owed = null;
            return false;
        }
        if (!reloads.ready(coordinator)) {
            return true;
        }
        if (owed.tries() >= OWED_TRIES) {
            room.owed = null;
            LOG.warn("A room the relay left stopped could not be started again after {} tries", OWED_TRIES);
            back(coordinator, owed.favouriteId(), ReloadSpec.Move.toStation(STOPPED, Set.of()));
            return true;
        }
        room.owed = owed.tried();
        reloads.send(coordinator, reloads.stationTarget(owed.favouriteId()),
            new ReloadSpec.Move(null, STOPPED, STOPPED, true), owed.unchanged(), result -> {
                if (result == ReloadSpec.Result.SENT || result == ReloadSpec.Result.MOVED_ON) {
                    room.owed = null;
                }
            });
        return true;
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
}
