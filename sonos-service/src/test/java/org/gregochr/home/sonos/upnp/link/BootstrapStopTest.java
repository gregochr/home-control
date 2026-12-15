package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What the bootstrap does when it is stopped while an attempt is under way (the link is closing). */
class BootstrapStopTest {

    private LinkRig rig;
    private ManualScheduler scheduler;
    private final HouseholdState state = new HouseholdState();
    private final AtomicInteger changes = new AtomicInteger();

    @BeforeEach
    void start() {
        rig = new LinkRig(1);
        scheduler = new ManualScheduler(rig.clock);
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    /** A scheduler that has been shut down: every schedule is refused, after running what a stop would do. */
    private static final class ShutDownScheduler implements Scheduler {

        private final Runnable beforeRefusing;

        ShutDownScheduler(Runnable beforeRefusing) {
            this.beforeRefusing = beforeRefusing;
        }

        @Override
        public ScheduledHandle schedule(Runnable task, Duration delay) {
            beforeRefusing.run();
            throw new RejectedExecutionException("shut down");
        }

        @Override
        public ScheduledHandle scheduleAtFixedRate(Runnable task, Duration initialDelay, Duration period) {
            throw new RejectedExecutionException("shut down");
        }
    }

    private Bootstrap findingNothing(Supplier<List<SsdpReplies.Found>> ssdp, Scheduler waits) {
        HouseholdFinder finder = HouseholdFinder.overTcp(ssdp, List::of, rig.calls, List.of(), address -> true,
            rig.ticker, TestTimings.normal().confirmTimeout());
        return new Bootstrap(finder, state, "", rig.cache, rig.transport::readTopology, waits, Runnable::run,
            rig.ticker, TestTimings.normal(), changes::incrementAndGet);
    }

    @Test
    void anAttemptThatEndsAfterAStopSchedulesNoRetry() {
        AtomicReference<Bootstrap> holder = new AtomicReference<>();
        Bootstrap bootstrap = findingNothing(() -> {
            holder.get().stop();
            return List.of();
        }, scheduler);
        holder.set(bootstrap);

        bootstrap.kick();

        assertThat(scheduler.pendingTasks()).isZero();
        bootstrap.kick();
        assertThat(scheduler.pendingTasks()).isZero();
    }

    @Test
    void aSchedulerShutDownByAStopBetweenTheCheckAndTheCallIsNotAnError() {
        AtomicReference<Bootstrap> holder = new AtomicReference<>();
        Bootstrap bootstrap = findingNothing(List::of, new ShutDownScheduler(() -> holder.get().stop()));
        holder.set(bootstrap);

        bootstrap.kick();
        bootstrap.kick();

        assertThat(changes.get()).as("the one attempt finished, and a stopped bootstrap starts no other").isEqualTo(1);
    }

    @Test
    void aSchedulerThatRefusesWhileTheWorkIsNotStoppedIsAnError() {
        Bootstrap bootstrap = findingNothing(List::of, new ShutDownScheduler(() -> { }));

        assertThatThrownBy(bootstrap::kick).isInstanceOf(RejectedExecutionException.class);
    }
}
