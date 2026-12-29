package org.gregochr.home.sonos.command;

import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;

import org.gregochr.home.platform.core.command.CommandId;

import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.RelayKey;
import org.gregochr.home.sonos.room.RelayUris;

/**
 * Giving rooms their favourite back: at start-up, rooms left holding a relay address by a run that crashed, and at
 * shutdown, every room playing the relay (docs/STEP-11.md 3.5). Both work with the relay switched off.
 */
final class RelayHandBack {

    /** How often a left-over room is tried. */
    static final int ATTEMPTS = 5;

    private static final Set<TransportState> ANY = EnumSet.allOf(TransportState.class);
    private static final Set<TransportState> HEARD = Set.of(TransportState.PLAYING, TransportState.TRANSITIONING);
    private static final Set<TransportState> STOPPED = Set.of(TransportState.STOPPED);
    /** What a room that was playing when first heard of may have come to since its relay died. */
    private static final Set<TransportState> WAS_PLAYING =
        Set.of(TransportState.PLAYING, TransportState.TRANSITIONING, TransportState.STOPPED);

    private final RelayReloads reloads;
    private final RelayPlays plays;
    private final RecoveryGate gate;
    private final SonosTransport transport;

    RelayHandBack(RelayReloads reloads, RelayPlays plays, RecoveryGate gate, SonosTransport transport) {
        this.gate = gate;
        this.reloads = reloads;
        this.plays = plays;
        this.transport = transport;
    }

    /** Gives left-over rooms their favourite, once the favourites are loaded. */
    void recover() {
        if (!reloads.favouritesListed()) {
            return;
        }
        plays.rooms().all().forEach(this::recover);
    }

    private void recover(PlayerId player, RelayRoom room) {
        // A room given up on stays left over, so that nothing else reloads it either, until its media changes.
        if (!room.leftOver || room.recoveries >= ATTEMPTS || !reloads.ready(player)) {
            return;
        }
        RelayUris.key(room.media).ifPresent(key -> recover(player, room, key));
    }

    private void recover(PlayerId player, RelayRoom room, RelayKey key) {
        // A room is started again only if it was playing, or music has been asked of it since this run started; whether
        // it may still be is the gate's to say.
        Set<TransportState> playIn = musicAsked(player, room) || room.owed != null ? ANY
            : room.firstTransport == TransportState.PLAYING ? WAS_PLAYING : HEARD;
        // Counted before the reload is queued: it may run, and give the try back, before this returns.
        room.countRecovery();
        Optional<CommandId> queued = reloads.send(player, reloads.stationTarget(key),
            ReloadSpec.Move.toStation(ANY, playIn), gate.leftOver(player).orQuietly(), result -> {
                // A room left stopped is from now on owed its music, which has tries of its own.
                if (result == ReloadSpec.Result.SENT || result == ReloadSpec.Result.MOVED_ON
                        || result == ReloadSpec.Result.OWED) {
                    room.leftOver = false;
                } else if (result == ReloadSpec.Result.WAIT) {
                    room.giveBackRecovery();
                }
            });
        // A reload the queue refused was no try.
        if (queued.isEmpty()) {
            room.giveBackRecovery();
        }
    }

    /**
     * Queues the reload that gives each room on the relay its favourite, and starts each room still owed its music.
     * It does not wait: the queues' own drain runs them, so shutdown has one limit. A room that was not playing stays
     * so.
     */
    void handBack() {
        plays.rooms().all().forEach(this::handBack);
    }

    private void handBack(PlayerId coordinator, RelayRoom room) {
        // Sent by this run, perhaps by a command still on its way: the reload waits for the coordinator's lock, so it
        // reads the speaker after that command, whichever room's queue the command is on. The cached topology is not
        // asked here, as such a command may be about to change who leads.
        Set<RelayKey> addresses = new LinkedHashSet<>(room.sentToRelay());
        boolean coordinates = transport.topology().flatMap(topology -> topology.groupOf(coordinator))
            .map(Group::coordinator).filter(coordinator::equals).isPresent();
        if (coordinates) {
            startLeftStopped(coordinator, room);
            // Left on the relay by an earlier run: known only from what the speaker has reported.
            RelayUris.key(room.media).ifPresent(addresses::add);
        }
        // Queued too after a debt: the Play that seemed to fail may have worked. No command count stands in its way,
        // only what the speaker says under the lock.
        // No gate for a room that plays: the read and the start are under the coordinator's lock, so a pause accepted
        // before shutdown has run (the read finds it paused), runs after the start and wins, or is dropped with its
        // queue.
        // One whose last intent is silence is handed back without being played.
        addresses.forEach(key -> reloads.sendLast(coordinator, reloads.stationTarget(key),
            ReloadSpec.Move.toStation(ANY, HEARD), () -> gate.quiet(coordinator), result -> { }));
    }

    /** A room owed its music, or stopped on a station it has not been heard on, is started if it may be. */
    private void startLeftStopped(PlayerId coordinator, RelayRoom room) {
        RelayRoom.Owed owed = room.owed;
        RelayRoom.Check check = room.check;
        if (owed != null) {
            start(coordinator, owed.key(), owed.cause());
        } else if (check != null && !plays.connected(coordinator, check)) {
            // Its speaker has not come to the relay: what the check would have given it back is given now.
            start(coordinator, check.key(), RecoveryGate.Cause.load(check.load()));
        }
    }

    private void start(PlayerId coordinator, RelayKey key, RecoveryGate.Cause cause) {
        Recovery may = gate.recovery(coordinator, cause);
        Recovery.Answer answer = may.ask();
        // One that must wait is queued all the same, behind what it waits for: there is no later tick.
        if (answer == Recovery.Answer.START || answer == Recovery.Answer.WAIT) {
            reloads.sendLast(coordinator, reloads.stationTarget(key),
                new ReloadSpec.Move(null, STOPPED, STOPPED, true), may, result -> { });
        }
    }

    /** Whether music was last asked of the room, and nothing is loaded for it yet. */
    private boolean musicAsked(PlayerId player, RelayRoom room) {
        return room.speaker.loaded().seq() == 0 && plays.counts().musicAsked(player);
    }
}
