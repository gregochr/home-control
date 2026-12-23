package org.gregochr.home.sonos.command;

import java.util.List;
import java.util.Optional;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteIds;
import org.gregochr.home.sonos.device.FavouriteRouting;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Playing;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.room.Catalogue;
import org.gregochr.home.sonos.room.RelayUris;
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
    private final CoordinatorHold hold;

    ReloadRunner(SonosTransport transport, RoomStates states, HouseholdLocks locks) {
        this.transport = transport;
        this.states = states;
        this.locks = locks;
        this.hold = new CoordinatorHold(locks, transport);
    }

    Outcome.Executed run(Run run, ReloadSpec spec) throws InterruptedException, HouseholdLocks.LockWaitException {
        ReloadSpec.Result result = ReloadSpec.Result.FAILED;
        try {
            Attempt attempt = locks.underTopologyRead(run.lockDeadline(),
                () -> locks.underCoordinator(spec.coordinator(), run.lockDeadline(), () -> attempt(run, spec)));
            result = attempt.result();
            return attempt.outcome();
        } finally {
            spec.done().accept(result);
        }
    }

    private Attempt attempt(Run run, ReloadSpec spec) {
        PlayerId coordinator = spec.coordinator();
        CallResult<List<Favourite>> browse = transport.favourites(coordinator, run.callDeadline());
        if (browse instanceof CallResult.Failure<List<Favourite>> failure) {
            return Attempt.failed(failure);
        }
        Optional<Favourite> favourite = ((CallResult.Ok<List<Favourite>>) browse).value().stream()
            .filter(found -> FavouriteIds.of(found.id()).equals(spec.favourite().id())).findFirst()
            .filter(found -> spec.favourite().uri().equals(found.uri())
                && FavouriteRouting.of(found) instanceof FavouriteRouting.Route.Direct);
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
        if (favourite.isEmpty() || group.isEmpty() || !spec.from().contains(now.transport()) || !loaded(spec, now)) {
            return Attempt.skipped(ReloadSpec.Result.SKIPPED);
        }
        Catalogue catalogue = states.catalogue();
        if (spec.toRelay() && RampCover.covers(catalogue, group.get().members(), run.context().ledger()::ramp)) {
            return Attempt.skipped(ReloadSpec.Result.RAMP);
        }
        return send(run, spec, favourite.get(), group.get(), now, catalogue);
    }

    /** The final checks, which wait for nothing, and then the send. */
    private Attempt send(Run run, ReloadSpec spec, Favourite favourite, Group group, Playing now,
                         Catalogue catalogue) {
        List<String> rooms = group.members().stream().flatMap(player -> catalogue.roomOf(player).stream())
            .map(Catalogue.RoomEntry::id).toList();
        boolean stillCoordinating = transport.topology().flatMap(topology -> topology.groupOf(spec.coordinator()))
            .filter(found -> spec.coordinator().equals(found.coordinator())).isPresent();
        if (!stillCoordinating || !spec.unchanged().getAsBoolean()) {
            return Attempt.skipped(ReloadSpec.Result.SKIPPED);
        }
        spec.windows().begin(rooms);
        CallResult<Void> sent = hold.load(run, spec.coordinator(), favourite, spec.relayUri(),
            spec.playIn().contains(now.transport()));
        spec.windows().sent(rooms);
        if (sent instanceof CallResult.Failure<Void> failure) {
            return Attempt.failed(failure);
        }
        states.playedFavourite(spec.coordinator(), spec.favourite().alias(), spec.favourite().uri());
        return new Attempt(ReloadSpec.Result.SENT, new Outcome.Succeeded(false, null));
    }

    /** Whether the speaker is still loaded with what the reload moves it from. */
    private static boolean loaded(ReloadSpec spec, Playing now) {
        return spec.toRelay() ? RelayUris.sameMedia(spec.favourite().uri(), now.mediaUri())
            : RelayUris.favouriteId(now.mediaUri()).filter(spec.favourite().id()::equals).isPresent();
    }
}
