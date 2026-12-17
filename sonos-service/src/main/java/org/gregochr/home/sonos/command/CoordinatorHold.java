package org.gregochr.home.sonos.command;

import java.util.Optional;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SonosTransport;

/**
 * Takes a coordinator's lock for a transport sequence and checks, once the lock is held, that the coordinator is still
 * the room's. A regroup is published by the link without T, so a coordinator read before the wait for its lock can be
 * stale when the lock comes: a play sent then would go to the group the room has left. A moved room is followed to its
 * new coordinator, a bounded number of times, and a room that keeps moving ends the command as {@code group-changed}.
 */
final class CoordinatorHold {

    /** How many coordinators a command follows a room through before it gives up. */
    private static final int ATTEMPTS = 3;

    /**
     * What runs on the coordinator, with its lock held.
     *
     * @param <R> what it returns
     */
    @FunctionalInterface
    interface OnCoordinator<R> {

        R run(PlayerId coordinator) throws InterruptedException, HouseholdLocks.LockWaitException;
    }

    private CoordinatorHold() {
    }

    /**
     * Runs the body under the lock of the room's coordinator.
     *
     * @param locks the household locks
     * @param transport where the topology is read
     * @param run the command
     * @param first the coordinator read before the wait
     * @param deadline when to stop waiting for each lock
     * @param body what to run on the coordinator, with its lock held and the room still in its group
     * @param <R> what the body returns
     * @return the body's result, or empty if the room's group changed on every attempt
     * @throws InterruptedException if interrupted while waiting
     * @throws HouseholdLocks.LockWaitException if a lock is not free in time
     */
    static <R> Optional<R> under(HouseholdLocks locks, SonosTransport transport, Run run, PlayerId first,
                                 Deadline deadline, OnCoordinator<R> body) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        PlayerId on = first;
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            PlayerId held = on;
            Optional<R> done = locks.underCoordinator(held, deadline,
                () -> current(transport, run).filter(held::equals).isPresent()
                    ? Optional.of(body.run(held)) : Optional.<R>empty());
            if (done.isPresent()) {
                return done;
            }
            Optional<PlayerId> now = current(transport, run);
            if (now.isEmpty()) {
                return Optional.empty();
            }
            on = now.get();
        }
        return Optional.empty();
    }

    private static Optional<PlayerId> current(SonosTransport transport, Run run) {
        return transport.topology().flatMap(topology -> topology.groupOf(run.room().player()))
            .map(Group::coordinator);
    }
}
