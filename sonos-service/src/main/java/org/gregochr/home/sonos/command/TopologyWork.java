package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.Collection;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Waiter;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.room.Catalogue;
import org.gregochr.home.sonos.room.GroupingValue;
import org.gregochr.home.sonos.room.RoomStates;

/**
 * What every command that changes the topology does around its calls, all under the topology write lock: a fresh
 * read, the verifying read after a regroup (which waits for a speaker that is slow to settle), and the publication of
 * what was read, so every affected room's state is in place before the command succeeds (docs/PLAN.md section 5.4a,
 * "Result"). Nothing here takes a device lock.
 */
final class TopologyWork {

    /** What a read came to: the topology, whether it was what the command waited for, or the failure to report. */
    record Read(Topology topology, boolean settled, Outcome.Executed failure) {
    }

    /** The first polls after a regroup, in milliseconds after it; later ones follow every second. */
    private static final long[] POLLS_MILLIS = {250, 500, 1000};
    private static final long LATER_POLL_MILLIS = 1000;

    private final SonosTransport transport;
    private final RoomStates states;
    private final Supplier<CommandQueues> queues;
    private final Waiter waiter;
    private final Duration verifyCap;

    TopologyWork(SonosTransport transport, RoomStates states, Supplier<CommandQueues> queues, Waiter waiter,
                 Duration verifyCap) {
        this.transport = transport;
        this.states = states;
        this.queues = queues;
        this.waiter = waiter;
        this.verifyCap = verifyCap;
    }

    /** One direct read of the topology from the room's own player: never the cache, never coalesced. */
    Read fresh(Run run) {
        return read(run, topology -> true);
    }

    /**
     * Reads until the topology satisfies the command, polling 250, 500 and 1000 ms after the call and then every
     * second, but never past the verify cap or the command's deadline. A read that fails ends it with that failure;
     * a topology that never satisfies the command ends it unsettled, carrying the last read.
     */
    Read verify(Run run, Predicate<Topology> done) throws InterruptedException {
        Deadline start = Deadline.after(run.context().ticker(), Duration.ZERO);
        Read current = read(run, done);
        for (int attempt = 0; !current.settled() && current.failure() == null; attempt++) {
            Duration after = offset(attempt);
            Deadline moment = start.plusNanos(after.toNanos());
            if (after.compareTo(verifyCap) > 0 || notBefore(moment, run.commandDeadline())) {
                return current;
            }
            pauseUntil(moment);
            current = read(run, done);
        }
        return current;
    }

    private Read read(Run run, Predicate<Topology> done) {
        CallResult<Topology> result = transport.readTopology(run.room().player(), run.callDeadline());
        return switch (result) {
            case CallResult.Ok<Topology> ok -> new Read(ok.value(), done.test(ok.value()), null);
            case CallResult.Failure<Topology> failure -> new Read(null, false, DeviceOutcomes.failed(failure));
        };
    }

    private static Duration offset(int attempt) {
        long millis = attempt < POLLS_MILLIS.length ? POLLS_MILLIS[attempt]
            : LATER_POLL_MILLIS * (attempt - POLLS_MILLIS.length + 2);
        return Duration.ofMillis(millis);
    }

    /**
     * Whether a poll at {@code moment} is not before the command's deadline: a poll exactly at it is not made. Both
     * are on the command's ticker, so the difference of their ticks is the wrap-safe order.
     */
    private static boolean notBefore(Deadline moment, Deadline limit) {
        return moment.tick() - limit.tick() >= 0;
    }

    private void pauseUntil(Deadline moment) throws InterruptedException {
        ReentrantLock lock = new ReentrantLock();
        Condition never = lock.newCondition();
        lock.lock();
        try {
            boolean waiting = !moment.hasPassed();
            while (waiting) {
                waiting = waiter.awaitUntil(never, moment) && !moment.hasPassed();
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * Publishes a topology the command read: the assembler applies it (so every room's grouping is updated before
     * success), then the settling of every room whose group changed, or whose volume the command set, is cleared and
     * the volumes are read again.
     *
     * @param before the topology the command started from
     * @param after the topology it read last
     * @param volumeSet the players whose volume the command wrote
     */
    void publish(Run run, Topology before, Topology after, Collection<PlayerId> volumeSet) {
        states.applyTopology(after);
        // One catalogue is read and applied to both command topologies, so the comparison of the grouping before and
        // after is like for like; no topology the assembler holds is joined to it.
        Catalogue catalogue = states.catalogue();
        CommandQueues commandQueues = queues.get();
        for (Catalogue.RoomEntry room : catalogue.rooms()) {
            boolean volumeChanged = volumeSet.contains(room.player());
            if (volumeChanged || changed(catalogue, before, after, room.player())) {
                commandQueues.clearSettling(room.resource());
            }
            if (volumeChanged) {
                transport.refresh(room.player(), EventService.RENDERING_CONTROL);
            }
        }
    }

    private static boolean changed(Catalogue catalogue, Topology before, Topology after, PlayerId player) {
        return !GroupingValue.of(catalogue, before, player).equals(GroupingValue.of(catalogue, after, player));
    }
}
