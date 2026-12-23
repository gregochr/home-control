package org.gregochr.home.sonos.command;

import java.util.List;
import java.util.Optional;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteIds;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Playing;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.room.Catalogue;
import org.gregochr.home.sonos.room.RoomStates;

/**
 * Runs a reload: T for reading, then the coordinator's lock. In order: the browse and the household read; for a move to
 * the relay the gate, and behind it the hand-back copy and the state's note of the address; then the speaker's direct
 * read of what it is doing, which is the last thing that may block, so that a stop or a pause made during any of those
 * waits is seen; then the final checks, which wait for nothing (that read, the ramps, shutdown, the group as the link
 * holds it and the command counts); then the send, which plays according to that read. A reload that finds anything
 * changed sends nothing and ends as a no-op.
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
        Optional<Favourite> favourite = ReloadGuard.favourite(spec, listed);
        if (!spec.move().relayed() || group.isEmpty() || favourite.isEmpty()) {
            return onPlayback(run, spec, favourite, group, done);
        }
        return spec.gate().send(coordinator, spec.favourite().id(), () -> {
            spec.gate().took(spec.favourite().id(), spec.favourite().alias(), favourite.get());
            states.relayHolds(spec.favourite().id(), favourite.get().uri());
            return onPlayback(run, spec, favourite, group, done);
        }, () -> Attempt.skipped(ReloadSpec.Result.SKIPPED));
    }

    /**
     * Reads what the speaker is doing, then makes the final checks, none of which waits for anything, and sends:
     * nothing that can block comes between that read and the send. The ramps are read from the queues' published views,
     * so a ramp accepted during any earlier wait is seen.
     */
    private Attempt onPlayback(Run run, ReloadSpec spec, Optional<Favourite> favourite, Optional<Group> group,
                               ReloadOnce done) {
        CallResult<Playing> playing = transport.playing(spec.coordinator(), run::callDeadline);
        if (playing instanceof CallResult.Failure<Playing> failure) {
            return Attempt.failed(failure);
        }
        Playing now = ((CallResult.Ok<Playing>) playing).value();
        if (group.isEmpty()) {
            return Attempt.skipped(ReloadSpec.Result.SKIPPED);
        }
        Optional<ReloadSpec.Result> refusal = ReloadGuard.refusal(spec, now);
        if (refusal.isPresent() || favourite.isEmpty() && spec.favourite().uri() != null) {
            return Attempt.skipped(refusal.orElse(ReloadSpec.Result.SKIPPED));
        }
        Catalogue catalogue = states.catalogue();
        if (spec.move().relayed()
                && RampCover.covers(catalogue, group.get().members(), run.context().ledger()::ramp,
                    run.context().ledger()::rampAccepted)) {
            return Attempt.skipped(ReloadSpec.Result.RAMP);
        }
        List<String> rooms = group.get().members().stream()
            .flatMap(player -> catalogue.roomOf(player).stream()).map(Catalogue.RoomEntry::id).toList();
        boolean stillCoordinating = transport.topology().flatMap(topology -> topology.groupOf(spec.coordinator()))
            .filter(found -> spec.coordinator().equals(found.coordinator())).isPresent();
        // Shutdown may have begun since the gate let this move in: it sends nothing more to the relay.
        boolean shutDown = spec.move().relayed() && spec.gate().closed();
        if (shutDown || !stillCoordinating || !spec.unchanged().getAsBoolean()) {
            return Attempt.skipped(ReloadSpec.Result.SKIPPED);
        }
        return send(run, spec, favourite.orElse(null), rooms, now, done);
    }

    private Attempt send(Run run, ReloadSpec spec, Favourite favourite, List<String> rooms, Playing now,
                         ReloadOnce done) {
        spec.windows().begin(rooms);
        ReloadSend.Sent sent = favourite == null ? sends.clear(run, spec.coordinator())
            : sends.load(run, spec, favourite, spec.move().playIn().contains(now.transport()));
        spec.windows().sent(rooms);
        if (favourite != null && sent.loaded()) {
            states.playedFavourite(spec.coordinator(), spec.favourite().alias(), spec.favourite().uri());
        }
        done.accept(sent.result());
        Outcome.Executed outcome = sent.failure() == null ? new Outcome.Succeeded(false, null)
            : DeviceOutcomes.failed(sent.failure());
        return new Attempt(sent.result(), outcome);
    }
}
