package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.gregochr.home.platform.core.testing.TestPatience.PATIENCE;

import java.time.Duration;
import java.util.UUID;

import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.liveness.LivenessReport;
import org.junit.jupiter.api.Test;

class QueueLivenessTest {

    private static final Duration LIMIT = Duration.ofSeconds(60);

    private final QueueHarness h = new QueueHarness("lounge");

    private String failingReason() {
        LivenessReport report = h.liveness.evaluate();
        return report.checks().values().stream().filter(check -> !check.healthy()).map(check -> check.reason())
            .findFirst().orElse("");
    }

    @Test
    void everyQueueRegistersFourChecksAndStartsHealthy() {
        LivenessReport report = h.liveness.evaluate();

        assertThat(report.checks()).containsOnlyKeys("queue hue:rooms/lounge worker",
            "queue hue:rooms/lounge running", "queue hue:rooms/lounge head", "queue hue:rooms/lounge lock");
        assertThat(report.healthy()).isTrue();
    }

    @Test
    void aCommandRunningFor60SecondsFailsTheRunningCheckAndNotBefore() {
        String[] reasons = new String[2];
        h.behaviour = (command, context) -> {
            h.clock.advance(LIMIT.minusMillis(1));
            reasons[0] = failingReason();
            h.clock.advance(Duration.ofMillis(1));
            reasons[1] = failingReason();
            return new Outcome.Succeeded(false, null);
        };
        h.enqueue("lounge", TestSpecs.on());

        h.runNext("lounge");

        assertThat(reasons[0]).isEmpty();
        assertThat(reasons[1]).isEqualTo("a command has been running for 60 s");
        assertThat(h.liveness.evaluate().healthy()).isTrue();
    }

    @Test
    void theLimitIsMaxRunPlusThirtySeconds() {
        QueueHarness custom = new QueueHarness(new QueueConfig(Duration.ofSeconds(5), Duration.ofSeconds(3)),
            "lounge");
        custom.enqueue("lounge", TestSpecs.on());

        custom.clock.advance(Duration.ofSeconds(35).minusMillis(1));
        assertThat(custom.liveness.evaluate().healthy()).isTrue();
        custom.clock.advance(Duration.ofMillis(1));
        assertThat(custom.liveness.evaluate().healthy()).isFalse();
    }

    @Test
    void aHeadWaitingFor60SecondsWithNothingRunningFailsTheHeadCheckAndRecovers() {
        h.enqueue("lounge", TestSpecs.on());

        h.clock.advance(LIMIT.minusMillis(1));
        assertThat(failingReason()).isEmpty();
        h.clock.advance(Duration.ofMillis(1));
        assertThat(failingReason()).isEqualTo("the head command has waited for 60 s");

        h.runNext("lounge");
        assertThat(h.liveness.evaluate().healthy()).isTrue();
    }

    @Test
    void aHeadIsNotChargedWhileACommandIsRunning() {
        boolean[] healthyWhileRunning = new boolean[1];
        h.behaviour = (command, context) -> {
            h.clock.advance(Duration.ofMinutes(2).minusSeconds(1));
            healthyWhileRunning[0] = h.liveness.evaluate().checks().get("queue hue:rooms/lounge head").healthy();
            return new Outcome.Succeeded(false, null);
        };
        h.enqueue("lounge", TestSpecs.on());
        h.enqueue("lounge", TestSpecs.group());

        h.runNext("lounge");

        assertThat(healthyWhileRunning[0]).isTrue();
    }

    @Test
    void aWorkerThatHasDiedFailsTheWorkerCheck() {
        LivenessRegistry registry = new LivenessRegistry();
        QueueDependencies deps = new QueueDependencies(h.store, h.clock, h.scheduler,
            (command, context) -> new Outcome.Succeeded(false, null), h.projection, (resource, cached) -> false,
            registry, runnable -> new Thread(() -> { }), () -> new UUID(5, 5));
        CommandQueues queues = new CommandQueues(deps);
        queues.register(QueueHarness.room("lounge"));
        assertThat(registry.evaluate().healthy()).isTrue();

        queues.start();

        await().atMost(PATIENCE).untilAsserted(() -> assertThat(registry.evaluate().checks()
            .get("queue hue:rooms/lounge worker").reason()).isEqualTo("the worker thread is dead"));
    }

    @Test
    void aClosedQueueWhoseWorkerHasStoppedIsNotReportedDead() {
        h.queues.start();
        h.queues.shutdown(Duration.ofSeconds(1));

        await().atMost(PATIENCE).untilAsserted(() -> assertThat(h.queues.queueFor(QueueHarness.room("lounge"))
            .orElseThrow().workerThread().isAlive()).isFalse());
        assertThat(h.liveness.evaluate().healthy()).isTrue();
    }
}
