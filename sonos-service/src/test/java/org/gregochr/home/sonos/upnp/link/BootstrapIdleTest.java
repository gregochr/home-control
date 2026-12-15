package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * When the bootstrap counts as idle: from the moment an attempt is handed to the executor until the attempt, both
 * discovery rounds included, has ended. A test that closes a link waits for this, so that no round is left to log
 * into the next test.
 */
class BootstrapIdleTest {

    private LinkRig rig;
    private ManualScheduler scheduler;
    private ExecutorService threads;
    private final AtomicInteger changes = new AtomicInteger();

    @BeforeEach
    void start() {
        rig = new LinkRig(1);
        scheduler = new ManualScheduler(rig.clock);
        threads = Executors.newVirtualThreadPerTaskExecutor();
    }

    @AfterEach
    void stop() {
        threads.close();
        rig.close();
    }

    private Bootstrap bootstrap(Supplier<List<SsdpReplies.Found>> ssdp, Supplier<List<SsdpReplies.Found>> mdns,
                                java.util.concurrent.Executor executor) {
        return bootstrap(ssdp, mdns, executor, changes::incrementAndGet);
    }

    private Bootstrap bootstrap(Supplier<List<SsdpReplies.Found>> ssdp, Supplier<List<SsdpReplies.Found>> mdns,
                                java.util.concurrent.Executor executor, Runnable changed) {
        HouseholdFinder finder = HouseholdFinder.overTcp(ssdp, mdns, rig.calls, List.of(), address -> true, rig.ticker,
            TestTimings.normal().confirmTimeout());
        return new Bootstrap(finder, new HouseholdState(), "", rig.cache, rig.transport::readTopology, scheduler,
            executor, rig.ticker, TestTimings.normal(), changed);
    }

    @Test
    void aBootstrapThatWasNeverKickedIsIdle() {
        assertThat(bootstrap(List::of, List::of, Runnable::run).idle()).isTrue();
    }

    @Test
    void anAttemptQueuedButNotYetRunningIsNotIdleAndItIsOnceItHasRun() {
        List<Runnable> queued = new ArrayList<>();
        Bootstrap bootstrap = bootstrap(List::of, List::of, queued::add);

        bootstrap.kick();

        assertThat(queued).hasSize(1);
        assertThat(bootstrap.idle()).as("handed to the executor, not started").isFalse();
        queued.get(0).run();
        assertThat(bootstrap.idle()).isTrue();
    }

    @Test
    void anAttemptIsNotIdleWhileARoundIsRunningAndTheOtherHasAlreadyEnded() throws Exception {
        CountDownLatch mdnsInside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Bootstrap bootstrap = bootstrap(List::of, () -> {
            mdnsInside.countDown();
            await(release);
            return List.of();
        }, threads);

        bootstrap.kick();

        assertThat(mdnsInside.await(TestPatience.PATIENCE.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS))
            .as("the mDNS round started").isTrue();
        assertThat(bootstrap.idle()).as("the SSDP round has ended and the mDNS one has not").isFalse();
        release.countDown();
        Eventually.await("the attempt to end", bootstrap::idle);
        assertThat(changes.get()).as("it was idle only once the attempt had told of its change").isOne();
    }

    @Test
    void anAttemptIsNotIdleWhileItsOwnRoundsRun() {
        AtomicBoolean idleInside = new AtomicBoolean(true);
        AtomicBoolean ran = new AtomicBoolean();
        Bootstrap[] holder = new Bootstrap[1];
        holder[0] = bootstrap(() -> {
            ran.set(true);
            idleInside.set(holder[0].idle());
            return List.of();
        }, List::of, Runnable::run);

        holder[0].kick();

        assertThat(ran).isTrue();
        assertThat(idleInside).isFalse();
        assertThat(holder[0].idle()).isTrue();
    }

    @Test
    void anExecutorThatRefusesTheAttemptLeavesTheBootstrapIdle() {
        Bootstrap bootstrap = bootstrap(List::of, List::of, task -> {
            throw new RejectedExecutionException("closed");
        });

        assertThatThrownBy(bootstrap::kick).isInstanceOf(RejectedExecutionException.class);

        assertThat(bootstrap.idle()).isTrue();
    }

    @Test
    void anAttemptThatThrowsInlineIsCountedDownOnceAndTheThrowReachesTheCaller() {
        AtomicBoolean fail = new AtomicBoolean(true);
        AtomicBoolean idleInsideLater = new AtomicBoolean(true);
        Bootstrap[] holder = new Bootstrap[1];
        holder[0] = bootstrap(() -> {
            idleInsideLater.set(holder[0].idle());
            return List.of();
        }, List::of, Runnable::run, () -> {
            if (fail.getAndSet(false)) {
                throw new IllegalStateException("the notice failed");
            }
        });

        assertThatThrownBy(holder[0]::kick).isInstanceOf(IllegalStateException.class)
            .hasMessage("the notice failed");

        assertThat(holder[0].idle()).as("counted down once, not twice").isTrue();
        scheduler.advance(Duration.ofHours(1));
        assertThat(idleInsideLater).as("a later attempt shows as running while it runs").isFalse();
        assertThat(holder[0].idle()).as("and idle once it has ended").isTrue();
    }

    @Test
    void aRetryThatIsWaitingIsIdleAndOneThatHasComeDueIsAnAttemptAgain() {
        List<Runnable> queued = new ArrayList<>();
        Bootstrap bootstrap = bootstrap(List::of, List::of, queued::add);
        bootstrap.kick();
        queued.remove(0).run();
        assertThat(scheduler.pendingTasks()).as("the retry waits").isOne();
        assertThat(bootstrap.idle()).as("a wait between attempts is idle").isTrue();

        scheduler.advance(Duration.ofHours(1));

        assertThat(queued).as("the retry came due and was handed over").hasSize(1);
        assertThat(bootstrap.idle()).isFalse();
        bootstrap.stop();
        queued.remove(0).run();
        assertThat(bootstrap.idle()).as("a stopped bootstrap ends the queued attempt without a round").isTrue();
        assertThat(changes.get()).as("the stopped attempt looked for nothing").isOne();
    }

    @Test
    void aStoppedBootstrapIsNotKickedIntoAnAttempt() {
        List<Runnable> queued = new ArrayList<>();
        Bootstrap bootstrap = bootstrap(List::of, List::of, queued::add);
        bootstrap.stop();

        bootstrap.kick();

        assertThat(queued).isEmpty();
        assertThat(bootstrap.idle()).isTrue();
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(TestPatience.SOCKET.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS)) {
                throw new IllegalStateException("never released");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
