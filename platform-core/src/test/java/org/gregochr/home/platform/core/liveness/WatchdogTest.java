package org.gregochr.home.platform.core.liveness;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class WatchdogTest {

    private final ManualScheduler scheduler = new ManualScheduler();
    private final LivenessRegistry registry = new LivenessRegistry();
    private final AtomicReference<Liveness> worker = new AtomicReference<>(Liveness.HEALTHY);
    private final List<Integer> halts = new ArrayList<>();
    private final List<String> loggedWhenHalting = new ArrayList<>();
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final Logger watchdogLogger = (Logger) LoggerFactory.getLogger(Watchdog.class);
    private ScheduledHandle handle;

    @BeforeEach
    void setUp() {
        registry.register("worker", worker::get);
        logs.start();
        watchdogLogger.addAppender(logs);
        Watchdog watchdog = new Watchdog(registry, scheduler.clock(), scheduler, status -> {
            halts.add(status);
            logs.list.forEach(event -> loggedWhenHalting.add(event.getLevel() + " " + event.getFormattedMessage()));
        });
        handle = watchdog.start();
    }

    @AfterEach
    void tearDown() {
        watchdogLogger.detachAppender(logs);
    }

    @Test
    void evaluatesEveryFiveSecondsAndNotBefore() {
        List<Integer> evaluations = new ArrayList<>();
        registry.register("counter", () -> {
            evaluations.add(evaluations.size());
            return Liveness.HEALTHY;
        });
        scheduler.advance(Duration.ofMillis(4999));
        assertThat(evaluations).isEmpty();
        scheduler.advance(Duration.ofMillis(1));
        assertThat(evaluations).hasSize(1);
        scheduler.advance(Duration.ofMillis(4999));
        assertThat(evaluations).hasSize(1);
        scheduler.advance(Duration.ofMillis(1));
        assertThat(evaluations).hasSize(2);
    }

    @Test
    void theConstantsAreFiveAndSixtySecondsAndStatusOne() {
        assertThat(Watchdog.PERIOD_SECONDS).isEqualTo(5);
        assertThat(Watchdog.LIMIT_SECONDS).isEqualTo(60);
        assertThat(Watchdog.HALT_STATUS).isEqualTo(1);
    }

    @Test
    void aHealthyProcessIsNeverHalted() {
        scheduler.advance(Duration.ofMinutes(10));
        assertThat(halts).isEmpty();
    }

    @Test
    void doesNotHaltAfterFiftyFiveSecondsOfFailure() {
        worker.set(Liveness.failing("worker thread is dead"));
        scheduler.advance(Duration.ofSeconds(5));
        scheduler.advance(Duration.ofSeconds(55));
        assertThat(halts).isEmpty();
    }

    @Test
    void haltsAtExactlySixtySecondsOfContinuousFailure() {
        worker.set(Liveness.failing("worker thread is dead"));
        scheduler.advance(Duration.ofSeconds(5));
        scheduler.advance(Duration.ofSeconds(55));
        assertThat(halts).isEmpty();
        scheduler.advance(Duration.ofSeconds(5));
        assertThat(halts).containsExactly(1);
    }

    @Test
    void stillHaltsOnTheTickAfterTheLimit() {
        worker.set(Liveness.failing("worker thread is dead"));
        scheduler.advance(Duration.ofSeconds(5));
        scheduler.advance(Duration.ofSeconds(55));
        scheduler.advance(Duration.ofSeconds(5));
        scheduler.advance(Duration.ofSeconds(5));
        assertThat(halts).containsExactly(1, 1);
    }

    @Test
    void logsTheReasonAtErrorBeforeHalting() {
        worker.set(Liveness.failing("worker thread is dead"));
        scheduler.advance(Duration.ofSeconds(65));
        assertThat(halts).hasSize(1);
        assertThat(loggedWhenHalting).containsExactly(
            "ERROR Liveness check 'worker' has failed for 60 s: worker thread is dead. Halting the process.");
        assertThat(logs.list).extracting(ILoggingEvent::getLevel).containsOnly(Level.ERROR);
    }

    @Test
    void recoveryResetsTheCount() {
        worker.set(Liveness.failing("stuck"));
        scheduler.advance(Duration.ofSeconds(5));
        scheduler.advance(Duration.ofSeconds(50));
        worker.set(Liveness.HEALTHY);
        scheduler.advance(Duration.ofSeconds(5));
        worker.set(Liveness.failing("stuck again"));
        scheduler.advance(Duration.ofSeconds(5));
        scheduler.advance(Duration.ofSeconds(55));
        assertThat(halts).isEmpty();
        scheduler.advance(Duration.ofSeconds(5));
        assertThat(halts).containsExactly(1);
    }

    @Test
    void eachCheckIsCountedOnItsOwn() {
        AtomicReference<Liveness> listener = new AtomicReference<>(Liveness.HEALTHY);
        registry.register("listener", listener::get);
        worker.set(Liveness.failing("stuck"));
        scheduler.advance(Duration.ofSeconds(5));
        scheduler.advance(Duration.ofSeconds(35));
        listener.set(Liveness.failing("not bound"));
        scheduler.advance(Duration.ofSeconds(5));
        scheduler.advance(Duration.ofSeconds(20));
        assertThat(halts).containsExactly(1);
        assertThat(loggedWhenHalting).singleElement().asString().contains("'worker'").contains("stuck");
    }

    @Test
    void stopsEvaluatingWhenTheHandleIsCancelled() {
        worker.set(Liveness.failing("stuck"));
        handle.cancel();
        scheduler.advance(Duration.ofMinutes(5));
        assertThat(halts).isEmpty();
    }

    @Test
    void needsEveryCollaborator() {
        assertThatNullPointerException().isThrownBy(() -> new Watchdog(null, scheduler.clock(), scheduler, s -> { }))
            .withMessage("registry");
        assertThatNullPointerException().isThrownBy(() -> new Watchdog(registry, null, scheduler, s -> { }))
            .withMessage("clock");
        assertThatNullPointerException().isThrownBy(() -> new Watchdog(registry, scheduler.clock(), null, s -> { }))
            .withMessage("scheduler");
        assertThatNullPointerException().isThrownBy(() -> new Watchdog(registry, scheduler.clock(), scheduler, null))
            .withMessage("halter");
    }
}
