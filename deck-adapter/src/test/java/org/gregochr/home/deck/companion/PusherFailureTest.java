package org.gregochr.home.deck.companion;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import ch.qos.logback.classic.Level;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.client.testing.LogCapture;
import org.gregochr.home.platform.core.liveness.Liveness;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** How the pusher behaves when the API misbehaves, the worker dies or is interrupted, and what it never logs. */
class PusherFailureTest {

    private static Map<String, String> ordered(String... namesAndValues) {
        Map<String, String> values = new java.util.LinkedHashMap<>();
        for (int index = 0; index < namesAndValues.length; index += 2) {
            values.put(namesAndValues[index], namesAndValues[index + 1]);
        }
        return values;
    }

    private final PusherRig rig = new PusherRig().started();

    @AfterEach
    void stopTheWorker() {
        rig.close();
    }

    private void awaitRunning(boolean running) {
        Eventually.await("the worker to be " + (running ? "running" : "stopped"),
            () -> rig.pusher.running() == running);
    }

    @Test
    void anApiThatThrowsIsCompanionBeingDownAndNeverLeaksItsMessage() {
        try (LogCapture log = new LogCapture();
            PusherRig throwing = new PusherRig(PusherSettings.defaults(Duration.ofSeconds(60)),
                (name, value, deadline) -> {
                    throw new IllegalStateException("secret value " + value);
                }).started()) {
            throwing.offer("a", "1");
            Eventually.await("the failed push to be seen",
                () -> "no".equals(throwing.pusher.report().get("reachable")));

            assertThat(throwing.pusher.status("a")).isEqualTo(PushStatus.PENDING);
            assertThat(throwing.pusher.running()).isTrue();
            assertThat(log.everything()).isNotEmpty().noneMatch(line -> line.contains("secret"));
            assertThat(log.messages()).anyMatch(message -> message.contains("IllegalStateException"));
        }
    }

    @Test
    void anInterruptWithNoShutdownEndsTheWorkerAndTheLivenessCheckFails() {
        try (PusherRig interrupting = new PusherRig(PusherSettings.defaults(Duration.ofSeconds(60)),
            (name, value, deadline) -> {
                Thread.currentThread().interrupt();
                return new PushResult.Interrupted();
            }).started()) {
            interrupting.offer("a", "1");

            Eventually.await("the worker to stop", () -> !interrupting.pusher.running());

            assertThat(interrupting.liveness.evaluate().checks()).containsEntry("deck-companion",
                Liveness.failing("the Companion push thread has died"));
            assertThat(interrupting.pusher.report()).as("an interrupt says nothing about Companion")
                .containsEntry("reachable", "unknown");
            assertThat(interrupting.pusher.status("a")).isEqualTo(PushStatus.PENDING);
        }
    }

    @Test
    void aRuntimeExceptionOutsideTheCallKillsTheWorkerLoudlyAndShutdownDoesNotWaitForIt() throws Exception {
        try (LogCapture log = new LogCapture(); PusherRig failing = new PusherRig().started()) {
            failing.waiter.failNextWait(new IllegalStateException("secret detail"));

            Eventually.await("the worker to die", () -> !failing.pusher.workerThread().isAlive());

            assertThat(failing.liveness.evaluate().healthy()).isFalse();
            assertThat(log.events()).filteredOn(event -> event.getLevel() == Level.ERROR)
                .extracting(event -> event.getFormattedMessage())
                .containsExactly("The Companion push thread died of IllegalStateException");
            assertThat(log.everything()).noneMatch(line -> line.contains("secret detail"));
            PusherRig.within(() -> failing.pusher.shutdown(Map.of()));
        }
    }

    @Test
    void aWorkerThatDiesOfAnErrorFailsItsLivenessCheck() {
        try (LogCapture log = new LogCapture();
            PusherRig dying = new PusherRig(PusherSettings.defaults(Duration.ofSeconds(60)),
                (name, value, deadline) -> {
                    throw new LinkageError("gone");
                }).started()) {
            assertThat(dying.liveness.evaluate().healthy()).isTrue();
            dying.offer("a", "1");

            Eventually.await("the liveness check to fail", () -> !dying.liveness.evaluate().healthy());

            assertThat(dying.liveness.evaluate().checks()).containsKey("deck-companion");
            assertThat(log.events()).filteredOn(event -> event.getLevel() == Level.ERROR).hasSize(1);
        }
    }

    @Test
    void theLivenessCheckPassesBeforeStartAndWhileRunning() {
        PusherRig unstarted = new PusherRig();

        assertThat(unstarted.liveness.evaluate().healthy()).isTrue();
        assertThat(rig.liveness.evaluate().healthy()).isTrue();
        assertThat(rig.liveness.evaluate().checks()).containsOnlyKeys("deck-companion");
    }

    @Test
    void theWorkerIsADaemonThreadNamedForItsJob() {
        rig.offer("a", "1");
        rig.companion.awaitCalls(1);

        Thread worker = Thread.getAllStackTraces().keySet().stream()
            .filter(thread -> thread.getName().equals("deck-companion")).findFirst().orElseThrow();

        assertThat(worker.isDaemon()).isTrue();
    }


    @Test
    void theRunningSeamIsFalseBeforeStartTrueWhileRunningAndFalseAfterAStop() {
        PusherRig unstarted = new PusherRig();
        assertThat(unstarted.pusher.running()).isFalse();
        assertThat(unstarted.pusher.workerThread()).isNull();

        assertThat(rig.pusher.running()).isTrue();
        rig.pusher.shutdown(Map.of());

        awaitRunning(false);
    }

    @Test
    void aWorkerThatDiedOfAnErrorIsNotRunningAndItsLivenessSaysSo() {
        try (PusherRig dying = new PusherRig(PusherSettings.defaults(Duration.ofSeconds(60)),
            (name, value, deadline) -> {
                throw new LinkageError("gone");
            }).started()) {
            dying.offer("a", "1");

            Eventually.await("the worker to die", () -> !dying.pusher.workerThread().isAlive());

            assertThat(dying.pusher.running()).isFalse();
            assertThat(dying.liveness.evaluate().checks()).containsEntry("deck-companion",
                Liveness.failing("the Companion push thread has died"));
        }
    }

    @Test
    void anInterruptLeftByTheApiEndsTheWorkerBeforeItSendsAnythingElse() {
        AtomicReference<PusherRig> holder = new AtomicReference<>();
        try (PusherRig interrupting = new PusherRig(PusherSettings.defaults(Duration.ofSeconds(60)),
            (name, value, deadline) -> {
                Thread.currentThread().interrupt();
                holder.get().scheduler.advance(Duration.ofSeconds(1));
                return new PushResult.Ok(200);
            })) {
            holder.set(interrupting);
            interrupting.started();
            interrupting.pusher.offer(ordered("a", "1", "b", "1"));

            Eventually.await("the worker to stop", () -> !interrupting.pusher.running());

            assertThat(interrupting.pusher.status("b")).as("the second was due, but the interrupt came first")
                .isEqualTo(PushStatus.PENDING);
            assertThat(interrupting.pusher.status("a")).isEqualTo(PushStatus.OK);
        }
    }

    @Test
    void theStatusesCoverEveryConfiguredNameAndAgreeWithTheStatusOfEach() {
        rig.companion.answerFor("b", new PushResult.Missing());
        rig.offer("a", "1");
        rig.companion.awaitCalls(1);
        rig.awaitStatus("a", PushStatus.OK);
        rig.offer("b", "1");
        rig.advanceToNextCall();
        rig.awaitStatus("b", PushStatus.MISSING);

        Map<String, PushStatus> statuses = rig.pusher.statuses();

        assertThat(statuses).containsOnlyKeys(PusherRig.NAMES);
        PusherRig.NAMES.forEach(name -> assertThat(statuses.get(name)).as(name).isEqualTo(rig.pusher.status(name)));
        assertThat(statuses).containsEntry("a", PushStatus.OK).containsEntry("b", PushStatus.MISSING)
            .containsEntry("c", PushStatus.UNPUSHED);
        assertThat(List.copyOf(statuses.keySet())).isSorted();
    }

    @Test
    void theStatusesSnapshotReleasesTheLockForOtherThreads() throws Exception {
        rig.pusher.statuses();

        // The re-entrant lock hides a missing unlock from the calling thread, so ask from another one.
        try (var other = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var second = other.submit(() -> rig.pusher.statuses());
            assertThat(second.get(org.gregochr.home.platform.core.testing.TestPatience.SECONDS,
                java.util.concurrent.TimeUnit.SECONDS)).containsOnlyKeys(PusherRig.NAMES);
        }
    }
}
