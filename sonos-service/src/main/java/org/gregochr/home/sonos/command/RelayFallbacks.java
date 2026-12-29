package org.gregochr.home.sonos.command;

import java.net.InetAddress;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.time.Deadline;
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
    /**
     * How long each load of a debt is given to be heard before the next, by the tries made so far: every try restarts a
     * station that is still opening, so each wait is longer than the one before. All fit within the debt's time.
     */
    static final List<Duration> TRY_WAITS = Stream.of(10, 20, 40, 80, 160, 200).map(Duration::ofSeconds)
        .toList();
    private static final Duration READ_WITHIN = Duration.ofSeconds(3);

    private static final Logger LOG = LoggerFactory.getLogger(RelayFallbacks.class);
    private static final Set<TransportState> HEARD = Set.of(TransportState.PLAYING, TransportState.TRANSITIONING);
    private static final Set<TransportState> SILENT = Set.of(TransportState.PAUSED, TransportState.STOPPED);
    private static final Set<TransportState> STOPPED = Set.of(TransportState.STOPPED);
    private static final Set<TransportState> ANY = Set.of(TransportState.values());
    /** Where a room only just loaded on the relay is collected from. */
    private static final Set<TransportState> STOPPED_OR_PLAYING =
        Set.of(TransportState.PLAYING, TransportState.STOPPED);
    /** A speaker that could not connect may already show it has stopped. */
    private static final Set<TransportState> TRIED =
        Set.of(TransportState.PLAYING, TransportState.TRANSITIONING, TransportState.STOPPED);
    /** Where a speaker that has connected and not begun to play is found. */
    private static final Set<TransportState> QUIET = Set.of(TransportState.TRANSITIONING, TransportState.STOPPED);
    private static final Set<TransportState> NOT_PLAYING = Set.of(TransportState.TRANSITIONING,
        TransportState.STOPPED, TransportState.PAUSED);
    /** How long after its load a connected room may take to report that it plays. */
    private static final long HEARD_WITHIN_NANOS = Ticker.nanos(Duration.ofSeconds(10));
    /** The ends of a send back after which its check has nothing left to do. */
    private static final Set<ReloadSpec.Result> CHECK_OVER = Set.of(ReloadSpec.Result.SENT,
        ReloadSpec.Result.MOVED_ON, ReloadSpec.Result.HEARD);

    private final RelayDirectory directory;
    private final RelayPlays plays;
    private final RelayReloads reloads;
    private final RecoveryGate gate;
    private final SonosTransport transport;
    private final LongSupplier ticker;
    private final Executor judges;
    private final RelayPresses presses;

    RelayFallbacks(RelayDirectory directory, RelayPlays plays, RelayReloads reloads, RecoveryGate gate,
                   SonosTransport transport, Executor judges, LongSupplier ticker) {
        this.judges = judges;
        this.presses = new RelayPresses(directory, plays, gate, ticker);
        this.directory = directory;
        this.plays = plays;
        this.reloads = reloads;
        this.gate = gate;
        this.transport = transport;
        this.ticker = ticker;
    }

    /** Checks that speakers connected. */
    void checkConnections() {
        plays.rooms().all().forEach((coordinator, room) -> {
            presses.check(coordinator, room);
            checkConnection(coordinator, room);
        });
    }

    private void checkConnection(PlayerId coordinator, RelayRoom room) {
        RelayRoom.Check check = room.check;
        // One whose load is still on its way is not yet due for anything.
        if (check == null || check.due() == null) {
            return;
        }
        if (brokenUp(coordinator, room, check)) {
            room.swapCheck(check, null);
        } else if (!check.due().hasPassed()) {
            return;
        } else if (!coordinates(coordinator)) {
            room.swapCheck(check, null);
        } else if (check.pressed()) {
            connectedCheck(coordinator, room, check);
        } else if (connected(coordinator, check)) {
            directory.connected();
            connectedCheck(coordinator, room, check);
        } else {
            unconnectedCheck(coordinator, room, check);
        }
    }

    private boolean brokenUp(PlayerId coordinator, RelayRoom room, RelayRoom.Check check) {
        if (room.heardSince(check) || room.speaker.seenSince(check.load())
                || transport.topology().isEmpty()) {
            return false;
        }
        boolean regrouped = !check.group().isEmpty() && !check.group().equals(members(coordinator));
        return !coordinates(coordinator) || regrouped && !holds(coordinator, check.key());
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
     * A speaker that has connected may still play nothing: it is given its station's own address; after a move of music
     * that was seen, one found stopped or paused is a person's doing, and is given it without playing.
     */
    private void connectedCheck(PlayerId coordinator, RelayRoom room, RelayRoom.Check check) {
        boolean moved = movedSeen(coordinator, room, check);
        boolean paused = movedPaused(coordinator, room, moved);
        // A press's check is not answered by what an earlier pause said, while the speaker is only opening since.
        boolean opening = check.pressed() && room.transport == TransportState.TRANSITIONING;
        Recovery may = mayFor(coordinator, check, moved, opening);
        Recovery.Answer answer = !paused && !opening && room.heardSince(check) ? Recovery.Answer.NO : may.ask();
        if (answer.refused() || check.pressed() && room.transport == TransportState.PLAYING) {
            room.swapCheck(check, null);
        } else if (paused || dueBack(room, check)) {
            giveBack(coordinator, room, check, moved ? NOT_PLAYING : QUIET, may);
        }
    }

    /** A move of music that was seen; a speaker out of reach since is owed its music, whatever it says now. */
    private boolean movedSeen(PlayerId coordinator, RelayRoom room, RelayRoom.Check check) {
        return !check.pressed() && !room.speaker.lost() && plays.seen(coordinator);
    }

    /** Whether a moved room is paused, which only a person does: written down as that. */
    private boolean movedPaused(PlayerId coordinator, RelayRoom room, boolean moved) {
        boolean paused = moved && room.transport == TransportState.PAUSED;
        if (paused) {
            plays.pausedByPerson(coordinator);
        }
        return paused;
    }

    /**
     * The gate's answer for a check: a person's stop of a moved room loads without playing; a press's check taken while
     * the speaker is only opening is not over for what was seen earlier.
     */
    private Recovery mayFor(PlayerId coordinator, RelayRoom.Check check, boolean moved, boolean opening) {
        Recovery gated = gate.recovery(coordinator,
            new RecoveryGate.Cause(check.load(), !opening, check.load().at()));
        return moved ? gated.quietlyWhere(() -> plays.stoppedInApp(coordinator)) : gated;
    }

    private boolean dueBack(RelayRoom room, RelayRoom.Check check) {
        return room.transport == TransportState.STOPPED
            || ticker.getAsLong() - check.load().at() >= HEARD_WITHIN_NANOS;
    }

    private void giveBack(PlayerId coordinator, RelayRoom room, RelayRoom.Check check, Set<TransportState> found,
                          Recovery may) {
        if (!reloads.ready(coordinator)) {
            return;
        }
        // The runner reads the speaker first: one found playing after all is not touched.
        reloads.send(coordinator, reloads.stationTarget(check.key()), ReloadSpec.Move.toStation(found, found), may,
            result -> {
                if (CHECK_OVER.contains(result)) {
                    room.swapCheck(check, null);
                }
                // Found playing is no failed reload: a station that is silent is left at the next tick.
                if (result == ReloadSpec.Result.HEARD) {
                    room.settled();
                }
            });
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

    private void sendBack(PlayerId coordinator, RelayRoom room, RelayRoom.Check check) {
        Recovery may = gate.recovery(coordinator, RecoveryGate.Cause.load(check.load())).orQuietly();
        reloads.send(coordinator, reloads.stationTarget(check.key()), ReloadSpec.Move.toStation(ANY, TRIED), may,
            result -> {
                if (CHECK_OVER.contains(result)) {
                    room.swapCheck(check, null);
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
            back(coordinator, room, key.get());
        } else if (SILENT.contains(now) && untouched(room) && quiet(coordinator, room, key.get())) {
            quietly(coordinator, room, key.get());
        }
    }

    /**
     * Nothing will serve this address when the room is started: gives it the favourite's own, silently. Asked again
     * when it runs: a play that ends meanwhile opens a check, and the address is then that play's.
     */
    private void quietly(PlayerId coordinator, RelayRoom room, RelayKey key) {
        Recovery may = () -> !untouched(room) || gate.waiting(coordinator)
            ? Recovery.Answer.WAIT : Recovery.Answer.QUIET;
        reloads.send(coordinator, reloads.stationTarget(key), ReloadSpec.Move.toStation(SILENT, Set.of()), may,
            result -> { });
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

    /**
     * Moves a playing room off a station that has failed. What has been asked of the room since the station went
     * silent, or since the room was last loaded if that is later, holds it back.
     */
    private void back(PlayerId coordinator, RelayRoom room, RelayKey key) {
        long now = ticker.getAsLong();
        long silent = judged(coordinator, room, key).map(RelayStation::silence)
            .filter(silence -> silence.compareTo(SILENCE_MOST) >= 0).map(Ticker::nanos).orElse(0L);
        // Music asked for with nothing loaded since: it is given its ten seconds. A load has a wait of its own.
        long load = room.speaker.loaded().seq();
        if (gate.justPressed(coordinator, load)) {
            return;
        }
        long since = now - silent;
        Optional<Mark> press = gate.press(coordinator, load);
        if (press.isPresent() && press.get().at() - since > 0) {
            since = press.get().at();
        }
        if (room.speaker.loaded().seq() > 0 && room.speaker.loaded().at() - since > 0) {
            since = room.speaker.loaded().at();
        }
        RecoveryGate.Cause cause = new RecoveryGate.Cause(new Mark(plays.mark().seq(), since), false, now);
        Recovery may = gate.recovery(coordinator, cause);
        if (!may.ask().refused()) {
            reloads.send(coordinator, reloads.stationTarget(key), ReloadSpec.Move.toStation(HEARD, HEARD), may,
                result -> { });
        }
    }

    /**
     * Sees that each debt is still its room's. A debt ends 10 minutes after it was made. After a group change, late
     * reports are waited for: if its room then no longer holds the address or leads no group, a player that was in the
     * group, leads one, holds the address, is stopped and has been told nothing is owed in its place. Only then does it
     * matter what its own room has been told.
     */
    void passOnDebts() {
        if (transport.topology().isPresent()) {
            plays.rooms().all().forEach(this::passOnDebt);
        }
    }

    private void passOnDebt(PlayerId owner, RelayRoom room) {
        RelayRoom.Owed owed = room.owed;
        // A try under way is noted first: what it leaves owed must be this debt, with its age.
        if (owed == null || room.busy()) {
            return;
        }
        RelayRoom.Standing before = owed.standing();
        boolean gone = before.away() && !before.waiting();
        if (gone || gate.expired(owner, owed.cause())) {
            room.swapOwed(owed, null);
            return;
        }
        boolean leads = coordinates(owner);
        boolean holding = leads && holds(owner, owed.key());
        RelayRoom.Standing now = standing(owner, before, leads, holding);
        RelayRoom.Owed kept = owed.standing(now);
        room.swapOwed(owed, kept);
        if (!holding) {
            handOn(owner, room, kept);
        } else if (gate.told(owner)) {
            room.swapOwed(kept, null);
        }
    }

    /** The owner no longer holds what it was given, or leads no group: an heir takes the debt, or it waits. */
    private void handOn(PlayerId owner, RelayRoom room, RelayRoom.Owed kept) {
        Optional<PlayerId> heir = kept.standing().known().stream()
            .filter(player -> !player.equals(owner) && takesOver(player, kept)).findFirst();
        if (heir.isPresent()) {
            room.swapOwed(kept, null);
            plays.debts().owe(heir.get(), kept.key(), kept.cause(), kept.tries(), members(heir.get()));
        } else if (!kept.standing().waiting() && !members(owner).isEmpty()) {
            // One in no group at all is out of reach, and keeps its debt until it is too old.
            room.swapOwed(kept, null);
        }
    }

    private RelayRoom.Standing standing(PlayerId owner, RelayRoom.Standing before, boolean leads, boolean holding) {
        Set<PlayerId> group = members(owner);
        boolean regrouped = !before.group().isEmpty() && !before.group().equals(group);
        Set<PlayerId> known = new HashSet<>(before.known());
        if (leads) {
            known.addAll(group);
        }
        Deadline grace = before.grace();
        if (regrouped || !holding && grace == null) {
            grace = Deadline.after(ticker, RelayRoom.GRACE);
        } else if (holding && !before.waiting()) {
            grace = null;
        }
        // Away is led by another: one in no group has only vanished.
        return new RelayRoom.Standing(group, Set.copyOf(known), grace, before.doubted() && !regrouped,
            !leads && !group.isEmpty());
    }

    private boolean takesOver(PlayerId player, RelayRoom.Owed owed) {
        RelayRoom room = plays.rooms().of(player);
        return coordinates(player) && holds(player, owed.key()) && room.transport == TransportState.STOPPED
            && !gate.expired(player, owed.cause()) && !gate.told(player);
    }

    private Set<PlayerId> members(PlayerId player) {
        return plays.debts().groupOf(player);
    }

    /** Whether the player holds what a debt's room was given: the relay's address, or the station's own. */
    private boolean holds(PlayerId player, RelayKey key) {
        String media = plays.rooms().of(player).media;
        String station = reloads.stationTarget(key).uri();
        return RelayUris.key(media).filter(key::equals).isPresent()
            || media != null && station != null && RelayUris.sameMedia(station, media);
    }

    /**
     * Collects a debt: the one place. It is never collected blind, nor on what was last heard of the room, which may be
     * from before the load: the runner reads the speaker under its lock before anything is sent, and one found playing
     * its station's own address is left alone.
     *
     * @return whether the room is to be left alone this tick
     */
    private boolean owed(PlayerId coordinator, RelayRoom room) {
        RelayRoom.Owed owed = room.owed;
        if (owed == null) {
            return false;
        }
        if (gate.told(coordinator)) {
            room.swapOwed(owed, null);
            return false;
        }
        if (plays.debts().paid(coordinator, RoomSpeakers.of(transport, coordinator)::mayBe, stations(room, owed.key()))) {
            return false;
        }
        if (notYet(room, owed) || leftForNow(coordinator, owed)) {
            return true;
        }
        Recovery may = gate.recovery(coordinator, owed.cause());
        Recovery.Answer answer = may.ask();
        if (answer.refused() || answer == Recovery.Answer.WAIT) {
            return answer == Recovery.Answer.WAIT;
        }
        return owed.tries() >= OWED_TRIES ? giveUp(coordinator, room, owed) : tryAgain(coordinator, room, owed, may);
    }

    /**
     * A connection check still runs, or a load that was accepted has not had its time. One already found to have left
     * the room stopped waits for nothing but the back-off.
     */
    private boolean notYet(RelayRoom room, RelayRoom.Owed owed) {
        return room.check != null || !room.failedLoad(owed.cause()) && young(owed);
    }

    /** Whether the debt's load has not yet had the time it is given to be heard. */
    private boolean young(RelayRoom.Owed owed) {
        Duration wait = TRY_WAITS.get(Math.min(owed.tries(), OWED_TRIES));
        return ticker.getAsLong() - owed.cause().since().at() < Ticker.nanos(wait);
    }

    private Stream<RelayStation> stations(RelayRoom room, RelayKey key) {
        return Stream.concat(room.stationGivenFor(key).stream(), directory.served(key).stream());
    }

    /** One more try at a debt. */
    private boolean tryAgain(PlayerId coordinator, RelayRoom room, RelayRoom.Owed owed, Recovery may) {
        // One still opening when its load has had its time is collected too; so is one on the relay that says it plays
        // and takes nothing. On the station's own address the speaker's word that it plays stands.
        boolean relayed = RelayUris.key(room.media).isPresent();
        Set<TransportState> from = young(owed) ? relayed ? STOPPED_OR_PLAYING : STOPPED : relayed ? TRIED : QUIET;
        reloads.send(coordinator, reloads.stationTarget(owed.key()), new ReloadSpec.Move(null, from, from, true), may,
            result -> { });
        return true;
    }

    /** Whether a debt is not tried at this tick: its reports still awaited, or the room not ready. */
    private boolean leftForNow(PlayerId coordinator, RelayRoom.Owed owed) {
        RelayRoom.Standing standing = owed.standing();
        boolean unsure = standing.waiting() && (standing.doubted() || !holds(coordinator, owed.key()));
        return unsure || !reloads.ready(coordinator);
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
        reloads.send(coordinator, reloads.stationTarget(owed.key()), ReloadSpec.Move.toStation(STOPPED, Set.of()),
            gate.recovery(coordinator, owed.cause()).orQuietly(), result -> { });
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
