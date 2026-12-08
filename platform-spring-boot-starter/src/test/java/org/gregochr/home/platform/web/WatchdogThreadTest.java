package org.gregochr.home.platform.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.liveness.Liveness;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.liveness.Watchdog;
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

    private static final long WAIT_SECONDS = 30;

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
                    release.await(WAIT_SECONDS, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }, Duration.ZERO);
        }
        assertThat(parked.await(WAIT_SECONDS, TimeUnit.SECONDS)).as("both scheduler threads are parked").isTrue();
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
                assertThat(ticked.await(WAIT_SECONDS, TimeUnit.SECONDS)).as("the watchdog ticked").isTrue();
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

        await().atMost(Duration.ofSeconds(WAIT_SECONDS)).until(() -> watchdogThreads() == before);
    }
}
