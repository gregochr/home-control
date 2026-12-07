package org.gregochr.home.sonos.command;

import java.util.Map;
import java.util.Optional;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.room.RoomStates;

/**
 * Playing a favourite or a stream (docs/PLAN.md sections 5.4a to 5.6). A play that names neither members nor a volume
 * takes T for reading and the coordinator's lock for the whole sequence. One that does takes T for writing and runs
 * the write phase ({@link PlayWrites}), then takes the coordinator's lock <em>while still holding T write</em>, which
 * is always free then, and downgrades T to read: no reader can reach the coordinator between the regroup and the
 * play. A refused play is followed, under T read, by one direct topology read; if the room's coordinator changed
 * (someone regrouped in the Sonos app), the command takes the new coordinator's lock and plays once more.
 */
final class PlayRunner {

    private final SonosTransport transport;
    private final RoomStates states;
    private final HouseholdLocks locks;
    private final PlayWrites writes;
    private final Runnable refreshFavourites;

    PlayRunner(SonosTransport transport, RoomStates states, HouseholdLocks locks, PlayWrites writes,
               Runnable refreshFavourites) {
        this.transport = transport;
        this.states = states;
        this.locks = locks;
        this.writes = writes;
        this.refreshFavourites = refreshFavourites;
    }

    /** Every problem of a play names the room, and a favourite's names the favourite as well. */
    Outcome.Executed run(Run run, PlaySpec spec) throws InterruptedException, HouseholdLocks.LockWaitException {
        Outcome.Executed outcome = spec.writesFirst() ? afterWrites(run, spec) : readOnly(run, spec);
        return DeviceOutcomes.withContext(outcome, context(spec, run));
    }

    private Outcome.Executed readOnly(Run run, PlaySpec spec) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        try (HouseholdLocks.Hold ignored = locks.readTopology(run.lockDeadline())) {
            Optional<PlayerId> coordinator = transport.topology()
                .flatMap(topology -> topology.groupOf(run.room().player())).map(Group::coordinator);
            if (coordinator.isEmpty()) {
                return DeviceOutcomes.gone();
            }
            return play(run, spec, coordinator.get(), locks.coordinator(coordinator.get(), run.lockDeadline()));
        }
    }

    private Outcome.Executed afterWrites(Run run, PlaySpec spec) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        try (HouseholdLocks.Hold write = locks.writeTopology(run.lockDeadline())) {
            PlayWrites.Written written = writes.write(run, spec);
            if (written.failure() != null) {
                return written.failure();
            }
            try (HouseholdLocks.Hold held = locks.coordinator(written.coordinator(), run.commandDeadline());
                 HouseholdLocks.Hold read = locks.downgrade(write)) {
                return play(run, spec, written.coordinator(), held);
            }
        }
    }

    private Outcome.Executed play(Run run, PlaySpec spec, PlayerId coordinator, HouseholdLocks.Hold held)
        throws InterruptedException, HouseholdLocks.LockWaitException {
        CallResult<FavouritePlay> result;
        try (held) {
            result = sequence(run, spec, coordinator);
        }
        PlayerId playedOn = coordinator;
        if (result instanceof CallResult.Refused<FavouritePlay>) {
            Optional<PlayerId> moved = movedCoordinator(run, coordinator);
            if (moved.isPresent()) {
                playedOn = moved.get();
                try (HouseholdLocks.Hold retry = locks.coordinator(playedOn, run.commandDeadline())) {
                    result = sequence(run, spec, playedOn);
                }
            }
        }
        return outcome(spec, run, playedOn, result);
    }

    /** After a refusal: the room's coordinator as a fresh read has it, if that is not the one that refused. */
    private Optional<PlayerId> movedCoordinator(Run run, PlayerId old) {
        CallResult<Topology> read = transport.readTopology(run.room().player(), run.callDeadline());
        return read instanceof CallResult.Ok<Topology> ok
            ? ok.value().groupOf(run.room().player()).map(Group::coordinator).filter(current -> !current.equals(old))
            : Optional.empty();
    }

    private CallResult<FavouritePlay> sequence(Run run, PlaySpec spec, PlayerId coordinator) {
        return switch (spec) {
            case FavouriteSpec favourite ->
                transport.playFavourite(coordinator, favourite.favouriteId(), run::callDeadline);
            case StreamSpec stream -> transport.playStream(coordinator, stream.stream(), run::callDeadline)
                .map(started -> FavouritePlay.played(stream.stream().uri()));
        };
    }

    private Outcome.Executed outcome(PlaySpec spec, Run run, PlayerId coordinator, CallResult<FavouritePlay> result) {
        Map<String, String> context = context(spec, run);
        return switch (result) {
            case CallResult.Failure<FavouritePlay> failure -> DeviceOutcomes.failed(failure, context);
            case CallResult.Ok<FavouritePlay> ok -> switch (ok.value().kind()) {
                case PLAYED -> played(spec, coordinator, ok.value().uri());
                case GONE -> {
                    refreshFavourites.run();
                    yield DeviceOutcomes.favouriteGone(context);
                }
                case NO_PLAYABLE_URI -> DeviceOutcomes.noPlayableUri(context);
            };
        };
    }

    private Outcome.Executed played(PlaySpec spec, PlayerId coordinator, String uri) {
        switch (spec) {
            case FavouriteSpec favourite -> states.playedFavourite(coordinator, favourite.alias(), uri);
            case StreamSpec stream -> states.playedStream(coordinator, stream.stream().title(), uri);
        }
        return new Outcome.Succeeded(false, null);
    }

    /** The room and the favourite a play's problem names; a stream's problem names the room only. */
    private static Map<String, String> context(PlaySpec spec, Run run) {
        return switch (spec) {
            case FavouriteSpec favourite -> Map.of("room", run.room().key().value(), "favourite", favourite.alias());
            case StreamSpec _ -> Map.of("room", run.room().key().value());
        };
    }
}
