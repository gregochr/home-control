package org.gregochr.home.sonos.command;

import java.net.InetAddress;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.RelayStation;
import org.gregochr.home.sonos.room.RelayDirectory;
import org.gregochr.home.sonos.room.RelayKey;
import org.gregochr.home.sonos.room.RelayUris;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Collects the debts: the one place (docs/STEP-11.md 3.5). A debt is never collected blind, nor on what was last heard
 * of the room, which may be from before the load: the runner reads the speaker under its lock before anything is sent,
 * and one found playing its station's own address is left alone.
 */
final class RelayCollector {

    /** The most tries at starting a room again. */
    static final int OWED_TRIES = 5;
    /**
     * How long each load of a debt is given to be heard before the next, by the tries made so far: every try restarts a
     * station that is still opening, so each wait is longer than the one before. All fit within the debt's time.
     */
    static final List<Duration> TRY_WAITS = Stream.of(10, 20, 40, 80, 160, 200).map(Duration::ofSeconds)
        .toList();

    private static final Logger LOG = LoggerFactory.getLogger(RelayCollector.class);
    private static final Set<TransportState> HEARD = Set.of(TransportState.PLAYING, TransportState.TRANSITIONING);
    private static final Set<TransportState> STOPPED = Set.of(TransportState.STOPPED);
    /** Where a room only just loaded on the relay is collected from. */
    private static final Set<TransportState> STOPPED_OR_PLAYING =
        Set.of(TransportState.PLAYING, TransportState.STOPPED);
    /** A speaker that could not connect may already show it has stopped. */
    private static final Set<TransportState> TRIED =
        Set.of(TransportState.PLAYING, TransportState.TRANSITIONING, TransportState.STOPPED);
    /** Where a speaker that has connected and not begun to play is found. */
    private static final Set<TransportState> QUIET = Set.of(TransportState.TRANSITIONING, TransportState.STOPPED);

    /** Whether the room is heard on a station that has failed. */
    @FunctionalInterface
    interface FailedStation {

        boolean under(PlayerId coordinator, RelayRoom room, RelayKey key);
    }

    private final RelayDirectory directory;
    private final RelayPlays plays;
    private final RelayReloads reloads;
    private final RecoveryGate gate;
    private final SonosTransport transport;
    private final FailedStation failed;
    private final LongSupplier ticker;

    RelayCollector(RelayDirectory directory, RelayPlays plays, RelayReloads reloads, RecoveryGate gate,
                   SonosTransport transport, FailedStation failed, LongSupplier ticker) {
        this.directory = directory;
        this.plays = plays;
        this.reloads = reloads;
        this.gate = gate;
        this.transport = transport;
        this.failed = failed;
        this.ticker = ticker;
    }

    /**
     * Looks at what the coordinator is owed.
     *
     * @return whether the room is to be left alone this tick
     */
    boolean collect(PlayerId coordinator, RelayRoom room) {
        RelayRoom.Owed owed = room.owed;
        if (owed == null) {
            return false;
        }
        if (owed.spell() != null && owed.spell().unspoken() && !gate.told(coordinator)) {
            return listen(coordinator, room, owed);
        }
        if (over(coordinator, room, owed)) {
            return false;
        }
        if (notYet(room, owed) || leftForNow(coordinator, owed)) {
            return true;
        }
        return attempt(coordinator, room, owed);
    }

    /** A try, if the gate lets one be made. */
    private boolean attempt(PlayerId coordinator, RelayRoom room, RelayRoom.Owed owed) {
        Recovery may = gate.recovery(coordinator, owed.cause());
        Recovery.Answer answer = may.ask();
        if (answer.refused() || answer == Recovery.Answer.WAIT) {
            return answer == Recovery.Answer.WAIT;
        }
        return owed.tries() >= OWED_TRIES ? giveUp(coordinator, room, owed) : tryAgain(coordinator, room, owed, may);
    }

    /**
     * A speaker out of reach has said nothing since. Nothing is sent and no try counted; after the 10 s a load is
     * given, one that answers is read, and that is its first word.
     */
    private boolean listen(PlayerId coordinator, RelayRoom room, RelayRoom.Owed owed) {
        if (gate.expired(coordinator, owed.cause())) {
            room.swapOwed(owed, null);
            return false;
        }
        if (!young(owed) && transport.status(coordinator).online() && reloads.ready(coordinator)) {
            reloads.send(coordinator, reloads.stationTarget(owed.key()),
                ReloadSpec.Move.toStation(Set.of(), Set.of()), gate.recovery(coordinator, owed.cause()),
                result -> { });
        }
        return true;
    }

    /** Whether nothing is to be done for the debt now: audio reaches the room again, or silence is asked of it. */
    private boolean over(PlayerId coordinator, RelayRoom room, RelayRoom.Owed owed) {
        if (backOnItsOwn(coordinator, room, owed)
                || plays.debts().paid(coordinator, speakers(coordinator), stations(room, owed.key()))) {
            return true;
        }
        if (!gate.told(coordinator)) {
            return false;
        }
        // A silence that reached the speaker ends the debt. One that did not only holds it: until a speaker that was
        // lost has been heard with that still the last word, or the debt is too old.
        if (gate.ended(coordinator) || owed.spell() != null || gate.expired(coordinator, owed.cause())) {
            room.swapOwed(owed, null);
        }
        return true;
    }

    /** A listener that was lost and is back: nothing is owed. */
    private boolean backOnItsOwn(PlayerId coordinator, RelayRoom room, RelayRoom.Owed owed) {
        boolean back = owed.spell() != null && owed.spell().unheard() && listened(coordinator, room, owed.key());
        if (back) {
            room.swapOwed(owed, null);
        }
        return back;
    }

    private boolean listened(PlayerId coordinator, RelayRoom room, RelayKey key) {
        Predicate<InetAddress> speakers = speakers(coordinator);
        return stations(room, key).anyMatch(station -> station.listeningFrom().stream().anyMatch(speakers));
    }

    private Predicate<InetAddress> speakers(PlayerId coordinator) {
        return RoomSpeakers.of(transport, coordinator)::mayBe;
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
        String only = owed.spell() == null ? null : owed.spell().address();
        reloads.send(coordinator, reloads.stationTarget(owed.key()), move(coordinator, room, owed, from), may,
            result -> {
                // The source was changed by someone: the debt is over at once.
                if (result == ReloadSpec.Result.MOVED_ON && only != null) {
                    room.paid();
                }
            });
        return true;
    }

    /** The load a try asks for: after a spell, what the speaker itself holds is asked first. */
    private ReloadSpec.Move move(PlayerId coordinator, RelayRoom room, RelayRoom.Owed owed, Set<TransportState> from) {
        Spell spell = owed.spell();
        BooleanSupplier still = spell != null && spell.unheard()
            ? () -> !listened(coordinator, room, owed.key()) : null;
        return new ReloadSpec.Move(null, from, from, true, spell == null ? null : spell.address(), still);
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
            if (failed.under(coordinator, room, owed.key())) {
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

    /** Whether the player holds what a debt's room was given: the relay's address, or the station's own. */
    private boolean holds(PlayerId player, RelayKey key) {
        String media = plays.rooms().of(player).media;
        String station = reloads.stationTarget(key).uri();
        return RelayUris.key(media).filter(key::equals).isPresent()
            || media != null && station != null && RelayUris.sameMedia(station, media);
    }
}
