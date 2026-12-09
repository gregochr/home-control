package org.gregochr.home.sonos.testing;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.testing.AdvancingWaiter;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.time.Waiter;
import org.gregochr.home.sonos.command.HouseholdLocks;
import org.gregochr.home.sonos.command.SonosExecutor;
import org.gregochr.home.sonos.room.DeviceSink;
import org.gregochr.home.sonos.room.RoomStates;

/**
 * What a {@link SonosRig} needs before its queues exist: the late-bound queues, which the executor and the state
 * sink reach only when a command runs, and a count of the favourites refreshes asked for.
 */
final class RigWiring {

    private final AtomicReference<CommandQueues> queues = new AtomicReference<>();
    private final AtomicInteger refreshes = new AtomicInteger();
    private volatile Runnable reportHook = () -> { };

    /** The sink of the rig's room states; it runs the report hook, on the publishing thread, for every report. */
    DeviceSink sink(StateStore store) {
        return new RigSink(store, queues(), () -> reportHook.run());
    }

    void onReport(Runnable action) {
        this.reportHook = action;
    }

    Supplier<CommandQueues> queues() {
        return queues::get;
    }

    void bind(CommandQueues bound) {
        queues.set(bound);
    }

    Runnable refresh() {
        return refreshes::incrementAndGet;
    }

    int refreshCount() {
        return refreshes.get();
    }

    /** The executor, with manual time for the waits between a regroup's reads. */
    SonosExecutor executor(FakeSonos sonos, RoomStates states, HouseholdLocks locks, ManualClock clock,
                           Duration relativeLockWait) {
        return new SonosExecutor(sonos, states, locks, queues(), refresh(), wakingWaiter(clock),
            new SonosExecutor.Timing(relativeLockWait, Duration.ofSeconds(2)));
    }

    /**
     * A waiter that advances manual time, and now and then wakes early without any time passing, as a real condition
     * can, so a wait has to check the clock again. It is deterministic: every third wait wakes early, every third
     * advances time and still reports a wake-up, the rest advance time and report the deadline.
     */
    private static Waiter wakingWaiter(ManualClock clock) {
        Waiter advancing = new AdvancingWaiter(clock);
        AtomicInteger waits = new AtomicInteger();
        return (condition, deadline) -> switch (waits.getAndIncrement() % 3) {
            case 0 -> true;
            case 1 -> advancing.awaitUntil(condition, deadline) || true;
            default -> advancing.awaitUntil(condition, deadline);
        };
    }
}
