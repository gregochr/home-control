package org.gregochr.home.sonos.command;

import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.room.RoomStates;

/**
 * Playing a favourite, a stream or an item (docs/PLAN.md sections 5.4a to 5.6). A play that names neither members nor
 * a volume takes T for reading and the coordinator's lock for the whole sequence. One that does takes T for writing
 * and runs the write phase ({@link PlayWrites}), then takes the coordinator's lock <em>while still holding T
 * write</em>, which is always free then, and downgrades T to read: no reader can reach the coordinator between the
 * regroup and the play. A refused play is followed, under T read, by one direct topology read; if the room's
 * coordinator changed (someone regrouped in the Sonos app), the command takes the new coordinator's lock and plays
 * once more. A play that takes T for reading checks, once it holds the coordinator's lock, that the coordinator is
 * still the room's ({@link CoordinatorHold}), as a regroup is published without T.
 */
final class PlayRunner {

    private final SonosTransport transport;
    private final RoomStates states;
    private final HouseholdLocks locks;
    private final PlayWrites writes;
    private final PlayOutcomes outcomes;
    private final CoordinatorHold hold;
    private final PlayRelay relay;

    PlayRunner(SonosTransport transport, RoomStates states, HouseholdLocks locks, TopologyWork work,
               Runnable refreshFavourites, SonosRamps ramps, PlayRelay relay) {
        this.relay = relay;
        this.transport = transport;
        this.states = states;
        this.locks = locks;
        this.writes = new PlayWrites(transport, states, work, locks, ramps);
        this.outcomes = new PlayOutcomes(refreshFavourites);
        this.hold = new CoordinatorHold(locks, transport);
    }

    /**
     * Every problem of a play names the room, and a favourite's names the favourite as well, a lock-wait timeout
     * included.
     */
    Outcome.Executed run(Run run, PlaySpec spec) throws InterruptedException {
        Outcome.Executed outcome;
        // Opening the station waits, so it happens before any lock.
        CoordinatorHold.PlayMark mark = relay.open(run, spec);
        try {
            outcome = spec.writesFirst() ? afterWrites(run, spec, mark) : readOnly(run, spec, mark);
        } catch (HouseholdLocks.LockWaitException e) {
            outcome = DeviceOutcomes.lockWait();
        }
        return DeviceOutcomes.withContext(outcome, PlayOutcomes.context(spec, run));
    }

    private Outcome.Executed readOnly(Run run, PlaySpec spec, CoordinatorHold.PlayMark mark)
        throws InterruptedException,
        HouseholdLocks.LockWaitException {
        return locks.underTopologyRead(run.lockDeadline(), () -> {
            Optional<Group> group = transport.topology()
                .flatMap(topology -> topology.groupOf(run.room().player()));
            Optional<Outcome.Failed> unusable = DeviceOutcomes.unusable(group);
            if (unusable.isPresent()) {
                return unusable.get();
            }
            PlayerId coordinator = group.get().coordinator();
            CoordinatorHold.Result<CallResult<FavouritePlay>> first = hold.play(run, coordinator,
                CoordinatorHold.Source.CACHE, run.lockDeadline(), spec, mark);
            return first.failure() != null ? first.failure()
                : afterFirst(run, spec, mark, first.sentTo(), first.value());
        });
    }

    /**
     * Writes under T for writing, then downgrades to T read and plays under the coordinator's lock, which is taken
     * while T is still held for writing, so no reader can reach the coordinator between the regroup and the play. A
     * refusal is followed by one more read and, if the coordinator changed, one more play, under T read again.
     */
    private Outcome.Executed afterWrites(Run run, PlaySpec spec, CoordinatorHold.PlayMark mark)
        throws InterruptedException,
        HouseholdLocks.LockWaitException {
        // No lock is held while waiting for older volume commands; see PlayWrites.awaitOlderVolumes.
        PlayWrites.Older older = writes.awaitOlderVolumes(run, spec);
        if (older.unusable() != null) {
            return older.unusable();
        }
        Set<PlayerId> waited = older.waited();
        AtomicReference<PlayWrites.Written> written = new AtomicReference<>();
        Optional<CallResult<FavouritePlay>> first = locks.writeThenRead(run.lockDeadline(), () -> {
            PlayWrites.Written done = writes.write(run, spec, waited);
            written.set(done);
            // A failed write plays nothing, but the lock API still wants a coordinator to lock: this room's own.
            return done.failure() == null ? done.coordinator() : run.room().player();
        }, () -> written.get().failure() == null
            ? Optional.of(hold.playHeld(run, written.get().coordinator(), spec, mark))
            : Optional.empty());
        if (first.isEmpty()) {
            return written.get().failure();
        }
        PlayerId coordinator = written.get().coordinator();
        if (!(first.get() instanceof CallResult.Refused<FavouritePlay>)) {
            return outcomes.of(spec, run, first.get());
        }
        return locks.underTopologyRead(run.commandDeadline(),
            () -> afterFirst(run, spec, mark, coordinator, first.get()));
    }

    /**
     * After the first play: a refusal is followed by a fresh read and, if the coordinator moved, one more play, which
     * re-reads the group directly once the new coordinator's lock is held ({@link CoordinatorHold}).
     */
    private Outcome.Executed afterFirst(Run run, PlaySpec spec, CoordinatorHold.PlayMark mark, PlayerId coordinator,
                                        CallResult<FavouritePlay> first) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        if (!(first instanceof CallResult.Refused<FavouritePlay>)) {
            return outcomes.of(spec, run, first);
        }
        Optional<PlayerId> moved = hold.movedCoordinator(run, coordinator);
        if (moved.isEmpty()) {
            return outcomes.of(spec, run, first);
        }
        CoordinatorHold.Result<CallResult<FavouritePlay>> retry = hold.play(run, moved.get(),
            CoordinatorHold.Source.DIRECT, run.commandDeadline(), spec, mark);
        return retry.failure() != null ? retry.failure() : outcomes.of(spec, run, retry.value());
    }
}
