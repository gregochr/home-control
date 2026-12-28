package org.gregochr.home.sonos.command;

import java.net.InetAddress;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.LongSupplier;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.time.Ticker;

import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.RelayStation;
import org.gregochr.home.sonos.relay.Verdict;
import org.gregochr.home.sonos.room.RelayDirectory;
import org.gregochr.home.sonos.room.RelayKey;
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
    /** Where a speaker that has connected and not begun to play is found. */
    private static final Set<TransportState> QUIET =
        Set.of(TransportState.TRANSITIONING, TransportState.STOPPED);
    /** How long after its send began a connected room may take to report that it plays. */
    private static final long HEARD_WITHIN_NANOS = Ticker.nanos(Duration.ofSeconds(10));

    private final RelayDirectory directory;
    private final RelayPlays plays;
    private final RelayReloads reloads;
    private final CommandCounts counts;
    private final SonosTransport transport;
    private final LongSupplier ticker;

    RelayFallbacks(RelayDirectory directory, RelayPlays plays, RelayReloads reloads, CommandCounts counts,
                   SonosTransport transport, LongSupplier ticker) {
        this.directory = directory;
        this.plays = plays;
        this.reloads = reloads;
        this.counts = counts;
        this.transport = transport;
        this.ticker = ticker;
    }

    /** Checks that speakers connected. */
    void checkConnections() {
        plays.rooms().all().forEach(this::checkConnection);
    }

    /**
     * A check stays until the room has reported PLAYING or paused, holds something else, or the station has been sent
     * back to it. A command since it was made only takes away the right to start a stopped room.
     */
    private void checkConnection(PlayerId coordinator, RelayRoom room) {
        RelayRoom.Check check = room.check;
        if (check == null || !check.due().hasPassed()) {
            return;
        }
        if (!coordinates(coordinator)) {
            room.swapCheck(check, null);
        } else if (connected(coordinator, check)) {
            directory.connected();
            connectedCheck(coordinator, room, check);
        } else {
            unconnectedCheck(coordinator, room, check);
        }
    }

    private void unconnectedCheck(PlayerId coordinator, RelayRoom room, RelayRoom.Check due) {
        RelayRoom.Check check = due;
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

    /**
     * A speaker that has connected may still play nothing: one that stopped, or has not begun in time, is given its
     * station's own address, unless the room was paused or commanded meanwhile.
     */
    private void connectedCheck(PlayerId coordinator, RelayRoom room, RelayRoom.Check check) {
        if (room.heardSince(check) || room.transport == TransportState.PAUSED || !check.unchanged().unsaid()) {
            room.swapCheck(check, null);
            return;
        }
        boolean stopped = room.transport == TransportState.STOPPED;
        boolean late = ticker.getAsLong() - check.since() >= HEARD_WITHIN_NANOS;
        if ((stopped || late) && reloads.ready(coordinator)) {
            // The runner reads the speaker first: one found playing after all is not touched.
            reloads.send(coordinator, reloads.stationTarget(check.key()),
                ReloadSpec.Move.toStation(QUIET, QUIET), check.unchanged().heldBy(coordinator), result -> {
                    if (result == ReloadSpec.Result.SENT || result == ReloadSpec.Result.MOVED_ON) {
                        room.swapCheck(check, null);
                    }
                });
        }
    }

    private boolean coordinates(PlayerId coordinator) {
        return transport.topology().flatMap(topology -> topology.groupOf(coordinator))
            .map(Group::coordinator).filter(coordinator::equals).isPresent();
    }

    /**
     * Whether any speaker of the room has connected since the check was made: to the station it was given the address
     * of, or to one made since for the same address.
     */
    private boolean connected(PlayerId coordinator, RelayRoom.Check check) {
        Set<InetAddress> speakers = RoomSpeakers.of(transport, coordinator).mine();
        return Stream.concat(Stream.of(check.station()), directory.served(check.key()).stream())
            .anyMatch(station -> speakers.stream()
                .anyMatch(speaker -> station.connectedSince(speaker, check.since())));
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
        reloads.send(coordinator, reloads.stationTarget(sent.key()), move, sent.unchanged(), result -> {
            if (result == ReloadSpec.Result.SENT || result == ReloadSpec.Result.MOVED_ON) {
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
        Optional<RelayKey> key = RelayUris.key(room.media);
        if (now == null || key.isEmpty() || !reloads.ready(coordinator)) {
            return;
        }
        if (HEARD.contains(now) && failed(coordinator, room, key.get())) {
            back(coordinator, key.get(), ReloadSpec.Move.toStation(HEARD, HEARD));
        } else if (SILENT.contains(now) && untouched(room) && quiet(coordinator, room, key.get())) {
            quietly(coordinator, room, key.get());
        }
    }

    /**
     * Nothing will serve this address when the room is started: gives it the favourite's own, silently. Asked again
     * before it is sent: a play that ends meanwhile opens a check, and the address is then that play's.
     */
    private void quietly(PlayerId coordinator, RelayRoom room, RelayKey key) {
        Claim unchanged = counts.unchanged(coordinator);
        reloads.send(coordinator, reloads.stationTarget(key), ReloadSpec.Move.toStation(SILENT, Set.of()),
            () -> unchanged.getAsBoolean() && untouched(room), result -> { });
    }

    /** Whether neither a check nor a debt is open: each would find the address gone and give the room up. */
    private static boolean untouched(RelayRoom room) {
        return room.check == null && room.owed == null;
    }

    /** Whether a quiet room's address should be its favourite's own by the time it is started again. */
    private boolean quiet(PlayerId coordinator, RelayRoom room, RelayKey key) {
        return !directory.servable(key) || directory.idleStale(key)
            || judged(coordinator, room, key).filter(RelayStation::refused).isPresent();
    }

    private void back(PlayerId coordinator, RelayKey key, ReloadSpec.Move move) {
        reloads.send(coordinator, reloads.stationTarget(key), move, counts.unchanged(coordinator),
            result -> { });
    }

    /**
     * Sees that each debt is still its room's. A room that joined another group is owed nothing: that group's
     * coordinator decides. One that left while it coordinated may have handed what it held to another of its group,
     * which is then owed in its place if it is stopped holding it.
     */
    void passOnDebts() {
        if (transport.topology().isPresent()) {
            plays.rooms().all().forEach(this::passOnDebt);
        }
    }

    private void passOnDebt(PlayerId owner, RelayRoom room) {
        RelayRoom.Owed owed = room.owed;
        if (owed == null) {
            return;
        }
        Optional<PlayerId> heir = owed.unchanged().group().stream()
            .filter(player -> !player.equals(owner) && coordinates(player) && holds(player, owed.key()))
            .findFirst();
        if (heir.isEmpty() && coordinates(owner)) {
            return;
        }
        room.swapOwed(owed, null);
        heir.filter(player -> owed.unchanged().unsaid())
            .map(player -> Map.entry(player, plays.rooms().of(player)))
            .filter(found -> found.getValue().transport == TransportState.STOPPED)
            .ifPresent(found -> found.getValue().owe(owed.key(), owed.unchanged().heldBy(found.getKey())));
    }

    /** Whether the player holds what a debt's room was given: the relay's address, or the station's own. */
    private boolean holds(PlayerId player, RelayKey key) {
        String media = plays.rooms().of(player).media;
        String station = reloads.stationTarget(key).uri();
        return RelayUris.key(media).filter(key::equals).isPresent()
            || media != null && station != null && RelayUris.sameMedia(station, media);
    }

    /** Starts a room that was left stopped, unless anyone has commanded it since. */
    private boolean owed(PlayerId coordinator, RelayRoom room) {
        RelayRoom.Owed owed = room.owed;
        if (owed == null) {
            return false;
        }
        if (!owed.unchanged().unsaid()) {
            room.swapOwed(owed, null);
            return false;
        }
        if (!reloads.ready(coordinator)) {
            return true;
        }
        if (owed.tries() >= OWED_TRIES) {
            return giveUp(coordinator, room, owed);
        }
        RelayRoom.Owed tried = owed.tried();
        room.swapOwed(owed, tried);
        // A room still heard on a station that has failed is moved off it too: the load that was to do so was lost.
        Set<TransportState> from = stillOnAFailedStation(coordinator, room, owed.key()) ? TRIED : STOPPED;
        Optional<CommandId> queued = reloads.send(coordinator, reloads.stationTarget(owed.key()),
            new ReloadSpec.Move(null, from, from, true), owed.unchanged().heldBy(coordinator), result -> {
                // A reload that was sent has paid it already.
                if (result == ReloadSpec.Result.MOVED_ON) {
                    room.paid();
                }
            });
        if (queued.isEmpty()) {
            // Refused, so it was no try: a speaker may be offline for much longer than the tries last.
            room.swapOwed(tried, owed);
        }
        return true;
    }

    /** After the last try: a heard room is left to the ordinary checks, a stopped one is taken off the relay. */
    private boolean giveUp(PlayerId coordinator, RelayRoom room, RelayRoom.Owed owed) {
        room.swapOwed(owed, null);
        if (HEARD.contains(room.transport)) {
            if (stillOnAFailedStation(coordinator, room, owed.key())) {
                // Given up: nothing reloads it again until what it holds changes.
                room.leftOver = true;
                room.recoveries = RelayHandBack.ATTEMPTS;
                // And not by this tick either: a load stops the room, and nothing would watch what it then owed.
                return true;
            }
            return false;
        }
        LOG.warn("A room the relay left stopped could not be started again after {} tries", OWED_TRIES);
        back(coordinator, owed.key(), ReloadSpec.Move.toStation(STOPPED, Set.of()));
        return true;
    }

    private boolean stillOnAFailedStation(PlayerId coordinator, RelayRoom room, RelayKey key) {
        return RelayUris.key(room.media).filter(key::equals).isPresent() && failed(coordinator, room, key);
    }

    /**
     * The station a room's speakers are connected to now: the one it was last seen or given on, while one of them is,
     * else the one served, which is then remembered as the room's.
     */
    private Optional<RelayStation> connected(PlayerId coordinator, RelayRoom room, RelayKey key) {
        RoomSpeakers speakers = RoomSpeakers.of(transport, coordinator);
        Optional<RelayStation> given = room.stationGivenFor(key).filter(speakers::on);
        if (given.isPresent()) {
            return given;
        }
        Optional<RelayStation> served = directory.served(key).filter(speakers::on);
        served.ifPresent(station -> room.give(key, station));
        return served;
    }

    /** The station to judge a room by: the one its speakers are on, else the one that would serve it. */
    private Optional<RelayStation> judged(PlayerId coordinator, RelayRoom room, RelayKey key) {
        return connected(coordinator, room, key).or(() -> directory.served(key));
    }

    /**
     * Whether the room's station is no good; the directory then leaves it alone for a time, if it is still the
     * favourite's. A room whose speakers are on no station, and whose address is served no more, has none that could
     * take it back. A short absence from a station that is still served is no failure.
     */
    private boolean failed(PlayerId coordinator, RelayRoom room, RelayKey key) {
        Optional<RelayStation> judged = judged(coordinator, room, key);
        if (judged.isEmpty()) {
            return true;
        }
        RelayStation found = judged.get();
        if (found.verdict() == Verdict.UNSUITABLE || found.failedJoins() >= JOINS_MOST) {
            directory.unsuitable(directory.stationOf(key), found);
            return true;
        }
        if (found.silence().compareTo(SILENCE_MOST) >= 0) {
            directory.noAudio(directory.stationOf(key), found);
            return true;
        }
        return found.refused();
    }
}
