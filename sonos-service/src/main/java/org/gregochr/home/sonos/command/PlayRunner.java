package org.gregochr.home.sonos.command;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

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
 * (someone regrouped in the Sonos app), the command takes the new coordinator's lock and plays once more. A play that
 * takes T for reading checks, once it holds the coordinator's lock, that the coordinator is still the room's
 * ({@link CoordinatorHold}), as a regroup is published without T.
 */
final class PlayRunner {

    private final SonosTransport transport;
    private final RoomStates states;
    private final HouseholdLocks locks;
    private final PlayWrites writes;
    private final Runnable refreshFavourites;

    PlayRunner(SonosTransport transport, RoomStates states, HouseholdLocks locks, TopologyWork work,
               Runnable refreshFavourites, SonosRamps ramps) {
        this.transport = transport;
        this.states = states;
        this.locks = locks;
        this.writes = new PlayWrites(transport, states, work, locks, ramps);
        this.refreshFavourites = refreshFavourites;
    }

    /**
     * Every problem of a play names the room, and a favourite's names the favourite as well, a lock-wait timeout
     * included.
     */
    Outcome.Executed run(Run run, PlaySpec spec) throws InterruptedException {
        Outcome.Executed outcome;
        try {
            outcome = spec.writesFirst() ? afterWrites(run, spec) : readOnly(run, spec);
        } catch (HouseholdLocks.LockWaitException e) {
            outcome = DeviceOutcomes.lockWait();
        }
        return DeviceOutcomes.withContext(outcome, context(spec, run));
    }

    private Outcome.Executed readOnly(Run run, PlaySpec spec) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        return locks.underTopologyRead(run.lockDeadline(), () -> {
            Optional<Group> group = transport.topology()
                .flatMap(topology -> topology.groupOf(run.room().player()));
            Optional<Outcome.Failed> unusable = DeviceOutcomes.unusable(group);
            if (unusable.isPresent()) {
                return unusable.get();
            }
            AtomicReference<PlayerId> used = new AtomicReference<>(group.get().coordinator());
            Optional<CallResult<FavouritePlay>> first = CoordinatorHold.under(locks, transport, run, used.get(),
                run.lockDeadline(), on -> {
                    used.set(on);
                    return sequence(run, spec, on);
                });
            return first.isEmpty() ? DeviceOutcomes.groupChanged() : afterFirst(run, spec, used.get(), first.get());
        });
    }

    /**
     * Writes under T for writing, then downgrades to T read and plays under the coordinator's lock, which is taken
     * while T is still held for writing, so no reader can reach the coordinator between the regroup and the play. A
     * refusal is followed by one more read and, if the coordinator changed, one more play, under T read again.
     */
    private Outcome.Executed afterWrites(Run run, PlaySpec spec) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        // No lock is held while waiting for older volume commands; see PlayWrites.awaitOlderVolumes.
        Set<PlayerId> waited = writes.awaitOlderVolumes(run, spec);
        AtomicReference<PlayWrites.Written> written = new AtomicReference<>();
        Optional<CallResult<FavouritePlay>> first = locks.writeThenRead(run.lockDeadline(), () -> {
            PlayWrites.Written done = writes.write(run, spec, waited);
            written.set(done);
            // A failed write plays nothing, but the lock API still wants a coordinator to lock: this room's own.
            return done.failure() == null ? done.coordinator() : run.room().player();
        }, () -> written.get().failure() == null
            ? Optional.of(sequence(run, spec, written.get().coordinator())) : Optional.empty());
        if (first.isEmpty()) {
            return written.get().failure();
        }
        PlayerId coordinator = written.get().coordinator();
        if (!(first.get() instanceof CallResult.Refused<FavouritePlay>)) {
            return outcome(spec, run, first.get());
        }
        return locks.underTopologyRead(run.commandDeadline(), () -> afterFirst(run, spec, coordinator, first.get()));
    }

    /** After the first play: a refusal is followed by a fresh read and, if the coordinator moved, one more play. */
    private Outcome.Executed afterFirst(Run run, PlaySpec spec, PlayerId coordinator,
                                        CallResult<FavouritePlay> first) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        if (!(first instanceof CallResult.Refused<FavouritePlay>)) {
            return outcome(spec, run, first);
        }
        Optional<PlayerId> moved = movedCoordinator(run, coordinator);
        if (moved.isEmpty()) {
            return outcome(spec, run, first);
        }
        CallResult<FavouritePlay> retry = locks.underCoordinator(moved.get(), run.commandDeadline(),
            () -> sequence(run, spec, moved.get()));
        return outcome(spec, run, retry);
    }

    /** After a refusal: the room's coordinator as a fresh read has it, if that is not the one that refused. */
    private Optional<PlayerId> movedCoordinator(Run run, PlayerId old) {
        CallResult<Topology> read = transport.readTopology(run.room().player(), run.callDeadline());
        return read instanceof CallResult.Ok<Topology> ok
            ? ok.value().groupOf(run.room().player()).map(Group::coordinator).filter(current -> !current.equals(old))
            : Optional.empty();
    }

    /**
     * The device calls of a play, under the coordinator's lock. A play that started is recorded here, while the lock is
     * still held, so two plays that share a coordinator record in the order their device calls were made: a play that
     * recorded after releasing the lock could be overtaken by the next one and overwrite its marker.
     */
    private CallResult<FavouritePlay> sequence(Run run, PlaySpec spec, PlayerId coordinator) {
        CallResult<FavouritePlay> result = switch (spec) {
            case FavouriteSpec favourite ->
                transport.playFavourite(coordinator, favourite.favouriteId(), run::callDeadline);
            case StreamSpec stream -> transport.playStream(coordinator, stream.stream(), run::callDeadline)
                .map(started -> FavouritePlay.played(stream.stream().uri()));
        };
        if (result instanceof CallResult.Ok<FavouritePlay> ok && ok.value().kind() == FavouritePlay.Kind.PLAYED) {
            mark(spec, coordinator, ok.value().uri());
        }
        return result;
    }

    private void mark(PlaySpec spec, PlayerId coordinator, String uri) {
        switch (spec) {
            case FavouriteSpec favourite -> states.playedFavourite(coordinator, favourite.alias(), uri);
            case StreamSpec stream -> states.playedStream(coordinator, stream.stream().title(), uri);
        }
    }

    private Outcome.Executed outcome(PlaySpec spec, Run run, CallResult<FavouritePlay> result) {
        Map<String, String> context = context(spec, run);
        return switch (result) {
            case CallResult.Failure<FavouritePlay> failure -> DeviceOutcomes.failed(failure, context);
            case CallResult.Ok<FavouritePlay> ok -> switch (ok.value().kind()) {
                case PLAYED -> new Outcome.Succeeded(false, null);
                case GONE -> {
                    refreshFavourites.run();
                    yield DeviceOutcomes.favouriteGone(context);
                }
                case NO_PLAYABLE_URI -> DeviceOutcomes.noPlayableUri(context);
            };
        };
    }

    /** The room and the favourite a play's problem names; a stream's problem names the room only. */
    private static Map<String, String> context(PlaySpec spec, Run run) {
        return switch (spec) {
            case FavouriteSpec favourite -> Map.of("room", run.room().key().value(), "favourite", favourite.alias());
            case StreamSpec _ -> Map.of("room", run.room().key().value());
        };
    }
}
