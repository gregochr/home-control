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
 * Runs a reload: T for reading, then the coordinator's lock. First everything that can block (the browse, the
 * household and the speaker read directly, the ramps), then the final checks, which wait for nothing (the group as the
 * link holds it and the command counts), then the send. A reload that finds anything changed sends nothing and ends as
 * a no-op.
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

    /** What the household and the speaker say, read directly, and the ramps. */
    private Attempt onSpeaker(Run run, ReloadSpec spec, Optional<Favourite> listed, ReloadOnce done) {
        PlayerId coordinator = spec.coordinator();
        CallResult<Topology> read = transport.readTopology(coordinator, run.callDeadline());
        if (read instanceof CallResult.Failure<Topology> failure) {
            return Attempt.failed(failure);
        }
        Optional<Group> group = ((CallResult.Ok<Topology>) read).value().groupOf(coordinator)
            .filter(found -> coordinator.equals(found.coordinator()));
        CallResult<Playing> playing = transport.playing(coordinator, run::callDeadline);
        if (playing instanceof CallResult.Failure<Playing> failure) {
            return Attempt.failed(failure);
        }
        Playing now = ((CallResult.Ok<Playing>) playing).value();
        if (group.isEmpty()) {
            return Attempt.skipped(ReloadSpec.Result.SKIPPED);
        }
        Optional<ReloadSpec.Result> refusal = ReloadGuard.refusal(spec, now);
        Optional<Favourite> favourite = ReloadGuard.favourite(spec, listed);
        if (refusal.isPresent() || favourite.isEmpty() && spec.favourite().uri() != null) {
            return Attempt.skipped(refusal.orElse(ReloadSpec.Result.SKIPPED));
        }
        Catalogue catalogue = states.catalogue();
        if (spec.move().relayed()
                && RampCover.covers(catalogue, group.get().members(), run.context().ledger()::ramp,
                    run.context().ledger()::rampAccepted)) {
            return Attempt.skipped(ReloadSpec.Result.RAMP);
        }
        return checked(run, spec, favourite.orElse(null), group.get(), now, done);
    }

    /**
     * What may block for a move to the relay, behind the gate, and then the final checks: the hand-back copy and the
     * state's note of the address. Neither matters if the checks then fail.
     */
    private Attempt checked(Run run, ReloadSpec spec, Favourite favourite, Group group, Playing now, ReloadOnce done) {
        if (!spec.move().relayed()) {
            return guarded(run, spec, favourite, group, now, done);
        }
        return spec.gate().send(spec.coordinator(), spec.favourite().id(), () -> {
            spec.gate().took(spec.favourite().id(), spec.favourite().alias(), favourite);
            states.relayHolds(spec.favourite().id(), favourite.uri());
            return guarded(run, spec, favourite, group, now, done);
        }, () -> Attempt.skipped(ReloadSpec.Result.SKIPPED));
    }

    /** The final checks, which wait for nothing, and then the send: nothing that can block comes between them. */
    private Attempt guarded(Run run, ReloadSpec spec, Favourite favourite, Group group, Playing now, ReloadOnce done) {
        List<String> rooms = group.members().stream()
            .flatMap(player -> states.catalogue().roomOf(player).stream()).map(Catalogue.RoomEntry::id).toList();
        boolean stillCoordinating = transport.topology().flatMap(topology -> topology.groupOf(spec.coordinator()))
            .filter(found -> spec.coordinator().equals(found.coordinator())).isPresent();
        if (!stillCoordinating || !spec.unchanged().getAsBoolean()) {
            return Attempt.skipped(ReloadSpec.Result.SKIPPED);
        }
        return send(run, spec, favourite, rooms, now, done);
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
