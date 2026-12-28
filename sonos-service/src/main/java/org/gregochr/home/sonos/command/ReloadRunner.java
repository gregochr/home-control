package org.gregochr.home.sonos.command;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.ResourceReads;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteIds;
import org.gregochr.home.sonos.device.GlobalPlayer;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Playing;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.Catalogue;
import org.gregochr.home.sonos.room.RoomStates;

/**
 * Runs a reload: T for reading, then the coordinator's lock. In order: the browse and the household read; for a move to
 * the relay the gate, and behind it the hand-back copy and the state's note of the address, the catalogue and every
 * room's ramp reads; then the speaker's direct read of what it is doing, which is the last thing that may block, so
 * that a stop or a pause made during any of those waits is seen; then the final checks, which wait for nothing (that
 * read, the ramps through the reads already found, shutdown, the group as the link holds it and the command counts);
 * then the send, which plays according to that read. No lock or monitor of the service is taken between the read and
 * the send ({@code ConcurrentHashMap} operations aside). A reload that finds anything changed sends nothing and ends
 * as a no-op.
 */
final class ReloadRunner {

    /** What one attempt came to: its result, and the command's outcome. */
    private record Attempt(ReloadSpec.Result result, Outcome.Executed outcome) {

        static Attempt skipped(ReloadSpec.Result result) {
            return new Attempt(result, new Outcome.Succeeded(true, null));
        }

        static Attempt failed(CallResult.Failure<?> failure) {
            return new Attempt(ReloadSpec.Result.FAILED, DeviceOutcomes.failed(failure));
        }
    }

    private final SonosTransport transport;
    private final RoomStates states;
    private final HouseholdLocks locks;
    private final Runnable refreshFavourites;
    private final CoordinatorHold hold;
    private final ReloadSend sends;

    ReloadRunner(SonosTransport transport, RoomStates states, HouseholdLocks locks, Runnable refreshFavourites) {
        this.transport = transport;
        this.states = states;
        this.locks = locks;
        this.refreshFavourites = refreshFavourites;
        this.hold = new CoordinatorHold(locks, transport);
        this.sends = new ReloadSend(hold, transport);
    }

    Outcome.Executed run(Run run, ReloadSpec spec) throws InterruptedException, HouseholdLocks.LockWaitException {
        ReloadOnce done = new ReloadOnce(spec.done());
        try {
            // From here its end is certain to be told, however long its waits and calls take.
            spec.done().started();
            Attempt attempt = locks.underTopologyRead(run.lockDeadline(),
                () -> locks.underCoordinator(spec.coordinator(), run.lockDeadline(), () -> attempt(run, spec, done)));
            done.accept(attempt.result());
            return attempt.outcome();
        } finally {
            // Only reached first when the attempt threw.
            done.accept(ReloadSpec.Result.FAILED);
        }
    }

    private Attempt attempt(Run run, ReloadSpec spec, ReloadOnce done) {
        PlayerId coordinator = spec.coordinator();
        Favourite copy = spec.favourite().copy();
        // A station is in no household's list, so there is nothing to browse for.
        if (copy != null && GlobalPlayer.isStation(copy)) {
            return onSpeaker(run, spec, Optional.of(copy), done);
        }
        CallResult<List<Favourite>> browse = transport.favourites(coordinator, run.callDeadline());
        if (browse instanceof CallResult.Ok<List<Favourite>> ok) {
            Optional<Favourite> listed = ok.value().stream()
                .filter(found -> FavouriteIds.of(found.id()).equals(spec.favourite().id())).findFirst();
            if (listed.isEmpty()) {
                refreshFavourites.run();
            }
            return onSpeaker(run, spec, listed, done);
        }
        // Back to the station, the kept copy says what to load: a failed browse does not stand in the way.
        return !spec.move().relayed() && spec.favourite().copy() != null
            ? onSpeaker(run, spec, Optional.empty(), done)
            : Attempt.failed((CallResult.Failure<List<Favourite>>) browse);
    }

    /**
     * What the household says, read directly, and for a move to the relay what must be noted before the address can be
     * sent: the copy and the state's note may block, so they come before the speaker is read. Neither is taken back if
     * a later check fails (docs/STEP-11.md 3.3).
     */
    private Attempt onSpeaker(Run run, ReloadSpec spec, Optional<Favourite> listed, ReloadOnce done) {
        PlayerId coordinator = spec.coordinator();
        CallResult<Topology> read = transport.readTopology(coordinator, run.callDeadline());
        if (read instanceof CallResult.Failure<Topology> failure) {
            return Attempt.failed(failure);
        }
        Optional<Group> group = ((CallResult.Ok<Topology>) read).value().groupOf(coordinator)
            .filter(found -> coordinator.equals(found.coordinator()));
        Optional<Favourite> favourite = titled(spec, ReloadGuard.favourite(spec, listed));
        if (!spec.move().relayed() || group.isEmpty() || favourite.isEmpty()) {
            return onPlayback(run, spec, favourite, group, done);
        }
        return spec.gate().send(coordinator, spec.favourite().key(), () -> {
            spec.gate().took(spec.favourite().id(), spec.favourite().alias(), favourite.get());
            states.relayHolds(spec.favourite().id(), favourite.get().uri());
            return onPlayback(run, spec, favourite, group, done);
        }, () -> Attempt.skipped(ReloadSpec.Result.SKIPPED));
    }

    /**
     * A station played by its number is loaded under the title it was loaded with. Asked here, with the coordinator's
     * lock held, so that a play that was still being sent when the reload was decided on has given its own.
     */
    private static Optional<Favourite> titled(ReloadSpec spec, Optional<Favourite> favourite) {
        Favourite copy = spec.favourite().copy();
        return copy == null || !GlobalPlayer.isStation(copy) ? favourite
            : favourite.map(found -> spec.gate().titled(spec.coordinator(), found));
    }

    /**
     * Finds what the ramp check reads, reads what the speaker is doing, then makes the final checks, none of which
     * waits for a device or a queue, and sends: of what can block, only a recovery's short look-up of commands still
     * to run (the command queues' monitor) comes between that read and the send. Looking a room's queue up takes the
     * queues' registry monitor, so it is done before the read; the reads found then read the queues' published views,
     * so a ramp accepted during any earlier wait is seen. A group member whose room was not in the catalogue then has
     * nothing prepared, so nothing is sent to the relay.
     */
    private Attempt onPlayback(Run run, ReloadSpec spec, Optional<Favourite> favourite, Optional<Group> group,
                               ReloadOnce done) {
        Catalogue catalogue = states.catalogue();
        // Used only for a move to the relay.
        Map<ResourceId, ResourceReads> ramps = rampReads(run, catalogue);
        CallResult<Playing> playing = transport.playing(spec.coordinator(), run::callDeadline);
        if (playing instanceof CallResult.Failure<Playing> failure) {
            return Attempt.failed(failure);
        }
        Playing now = ((CallResult.Ok<Playing>) playing).value();
        spec.gate().found(spec.coordinator(), now.transport(), now.mediaUri());
        Optional<ReloadSpec.Result> held = held(spec, favourite, group, now, catalogue, ramps);
        if (held.isPresent()) {
            return Attempt.skipped(held.get());
        }
        // Asked last: what a recovery may do is decided here and nowhere earlier.
        Recovery.Answer may = spec.recovery() == null ? Recovery.Answer.START : spec.recovery().ask();
        if (may == Recovery.Answer.WAIT || may.refused()) {
            return Attempt.skipped(may == Recovery.Answer.WAIT ? ReloadSpec.Result.WAIT : ReloadSpec.Result.SKIPPED);
        }
        boolean play = starts(spec, now.transport(), may);
        List<String> rooms = group.orElseThrow().members().stream()
            .flatMap(player -> catalogue.roomOf(player).stream()).map(Catalogue.RoomEntry::id).toList();
        return send(run, spec, favourite.orElse(null), group.orElseThrow().members(), rooms, play, done);
    }

    /** Whether the load is to start the room; a stop that a recovery undoes by it is noted. */
    private static boolean starts(ReloadSpec spec, TransportState now, Recovery.Answer may) {
        boolean stopped = now == TransportState.STOPPED;
        boolean play = spec.move().playIn().contains(now) && may != Recovery.Answer.HUSH
            && !(may == Recovery.Answer.QUIET && stopped);
        if (play && stopped && spec.recovery() != null) {
            spec.recovery().starting();
        }
        return play;
    }

    /** The final checks, none of which waits for anything: why nothing is sent, or empty to send. */
    private Optional<ReloadSpec.Result> held(ReloadSpec spec, Optional<Favourite> favourite, Optional<Group> group,
                                             Playing now, Catalogue catalogue,
                                             Map<ResourceId, ResourceReads> ramps) {
        if (group.isEmpty()) {
            return Optional.of(ReloadSpec.Result.SKIPPED);
        }
        Optional<ReloadSpec.Result> refusal = ReloadGuard.refusal(spec, now);
        if (refusal.isPresent() || favourite.isEmpty() && spec.favourite().uri() != null) {
            return Optional.of(refusal.orElse(ReloadSpec.Result.SKIPPED));
        }
        Optional<ReloadSpec.Result> ramped = spec.move().relayed()
            ? rampHolds(catalogue, group.get(), ramps) : Optional.empty();
        if (ramped.isPresent()) {
            return ramped;
        }
        // Shutdown may have begun since the gate let this move in: it sends nothing more to the relay.
        boolean shutDown = spec.move().relayed() && spec.gate().closed();
        return shutDown || ReloadGuard.overtaken(spec, transport)
            ? Optional.of(ReloadSpec.Result.SKIPPED) : Optional.empty();
    }

    /**
     * Why the ramps hold a move to the relay back, or empty: a member with no room in the catalogue has no reads
     * prepared, so nothing is known of its ramps; else a ramp covers a member. It waits for nothing.
     */
    private static Optional<ReloadSpec.Result> rampHolds(Catalogue catalogue, Group group,
                                                         Map<ResourceId, ResourceReads> ramps) {
        if (group.members().stream().anyMatch(player -> catalogue.roomOf(player).isEmpty())) {
            return Optional.of(ReloadSpec.Result.SKIPPED);
        }
        return RampCover.covers(catalogue, group.members(), room -> ramps.get(room).ramp(),
            room -> ramps.get(room).rampAccepted()) ? Optional.of(ReloadSpec.Result.RAMP) : Optional.empty();
    }

    private static Map<ResourceId, ResourceReads> rampReads(Run run, Catalogue catalogue) {
        return catalogue.rooms().stream().map(Catalogue.RoomEntry::resource)
            .collect(Collectors.toMap(Function.identity(), run.context().ledger()::reads));
    }

    private Attempt send(Run run, ReloadSpec spec, Favourite favourite, List<PlayerId> players, List<String> rooms,
                         boolean play, ReloadOnce done) {
        ReloadSend.Sent sent;
        spec.windows().begin(rooms);
        try {
            sent = favourite == null ? sends.clear(run, spec.coordinator())
                : sends.load(run, spec, favourite, play);
        } finally {
            spec.windows().sent(rooms);
        }
        boolean number = GlobalPlayer.isNumber(spec.favourite().id());
        // Nothing is loaded by a clear, which has no favourite.
        if (sent.loaded()) {
            if (number) {
                states.playedStation(spec.coordinator(), spec.favourite().uri(),
                    spec.move().relayed() && sent.result() == ReloadSpec.Result.SENT);
            } else {
                states.playedFavourite(spec.coordinator(), spec.favourite().alias(), spec.favourite().uri());
            }
        }
        done.accept(sent.result());
        // After the note that says where the room is now: a report of this load must not have ended its title.
        if (sent.loaded() && number) {
            spec.gate().tuned(players, favourite);
        }
        Outcome.Executed outcome = sent.failure() == null ? new Outcome.Succeeded(false, null)
            : DeviceOutcomes.failed(sent.failure());
        return new Attempt(sent.result(), outcome);
    }
}
