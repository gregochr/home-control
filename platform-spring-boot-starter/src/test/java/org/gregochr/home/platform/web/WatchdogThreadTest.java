package org.gregochr.home.platform.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.gregochr.home.platform.core.testing.TestPatience.PATIENCE;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.liveness.Liveness;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.liveness.Watchdog;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Scheduler;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;

/**
 * The watchdog runs on a thread of its own. A timer task that blocks on a queue lock held for ever takes a thread of
 * the shared scheduler with it; if the watchdog shared those threads, the one thing that notices would be starved.
 * These tests use the real scheduler and the real five-second period.
 */
@Tag("spring")
class WatchdogThreadTest {

    /** The wait for a tick: the first comes a whole real watchdog period after the start, so that is its floor. */
    private static final Duration TICK_WAIT = PATIENCE.plus(Duration.ofSeconds(Watchdog.PERIOD_SECONDS));
    private static final Duration HOLD = TestPatience.SOCKET.plus(Duration.ofSeconds(Watchdog.PERIOD_SECONDS));
    /** How long a parked scheduler task holds: past the first real tick, which it must outlast to be seen stuck. */


    private final WebApplicationContextRunner web = new WebApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class,
            HomePlatformWebAutoConfiguration.class));

    /** How many watchdog threads are alive; other cached contexts in the same JVM may have their own. */
    private static long watchdogThreads() {
        return Thread.getAllStackTraces().keySet().stream()
            .filter(thread -> thread.getName().equals(Watchdog.THREAD_NAME) && thread.isAlive()).count();
    }

    /** Parks a task on every thread of the shared scheduler, and returns the latch that lets them go. */
    private static CountDownLatch blockEverySchedulerThread(Scheduler shared) throws InterruptedException {
        int threads = 2;
        CountDownLatch parked = new CountDownLatch(threads);
        CountDownLatch release = new CountDownLatch(1);
        for (int i = 0; i < threads; i++) {
            shared.schedule(() -> {
                parked.countDown();
                try {
                    release.await(HOLD.toSeconds(), TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }, Duration.ZERO);
        }
        assertThat(parked.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).as("both scheduler threads are parked")
            .isTrue();
        return release;
    }

    @Test
    void theWatchdogTicksOnItsOwnThreadWhileEveryThreadOfTheSharedSchedulerIsBlocked() {
        web.run(context -> {
            CountDownLatch ticked = new CountDownLatch(1);
            AtomicReference<String> thread = new AtomicReference<>();
            context.getBean(LivenessRegistry.class).register("probe", () -> {
                thread.set(Thread.currentThread().getName());
                ticked.countDown();
                return Liveness.OK;
            });
            CountDownLatch release = blockEverySchedulerThread(context.getBean(Scheduler.class));
            try {
                assertThat(ticked.await(TICK_WAIT.toSeconds(), TimeUnit.SECONDS)).as("the watchdog ticked").isTrue();
                assertThat(thread.get()).isEqualTo(Watchdog.THREAD_NAME);
            } finally {
                release.countDown();
            }
        });
    }

    @Test
    void theWatchdogThreadEndsWhenTheContextCloses() {
        long before = watchdogThreads();

        web.run(context -> assertThat(watchdogThreads()).as("one more while the context is up")
            .isEqualTo(before + 1));

        await().atMost(PATIENCE).until(() -> watchdogThreads() == before);
    }
}
