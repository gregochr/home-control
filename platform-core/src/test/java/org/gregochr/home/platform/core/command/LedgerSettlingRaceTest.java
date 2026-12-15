package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.testing.Bounded;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.testing.WatchingReports;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A worker's {@code clearSettling} (through its context's ledger) against a device report that a link thread makes
 * under the service's publication lock. Both take the resource's queue lock, so one goes first and the other waits;
 * whichever order it is, nothing is left desired, and the state shows the report. The race is forced with gates:
 * the report is held inside the queue lock (in the projection's match check) until the worker is known to be waiting
 * for that lock, so no sleep and no luck of the schedule decides it.
 */
class LedgerSettlingRaceTest {

    private final QueueHarness h = new QueueHarness("lounge");
    private final ResourceId lounge = QueueHarness.room("lounge");
    private final DeviceReports reports = DeviceReports.of(() -> h.queues);
    private final ReentrantLock publication = new ReentrantLock();

    private static FakeCommandSpec clearsSettling() {
        return FakeCommandSpec.named("noop").build();
    }

    private void settling() {
        reports.report(lounge, new Lamp("off"));
        h.enqueue("lounge", TestSpecs.on());
        h.runNext("lounge");
        assertThat(h.desired("lounge", "lighting")).isEqualTo("on");
    }

    private static void await(CountDownLatch latch, String what) {
        try {
            if (!latch.await(TestPatience.SECONDS, TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting for " + what);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted waiting for " + what, e);
        }
    }

    private void publishUnderTheLock(String lighting) {
        publication.lock();
        try {
            reports.report(lounge, new Lamp(lighting));
        } finally {
            publication.unlock();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"on", "off"})
    void aWorkersClearWaitingForTheQueueLockOfAReportEndsWithNothingDesired(String lighting) throws Exception {
        settling();
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch proceed = new CountDownLatch(1);
        CountDownLatch reportInside = new CountDownLatch(1);
        CountDownLatch releaseReport = new CountDownLatch(1);
        AtomicBoolean aboutToClear = new AtomicBoolean();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        h.projection.settledBy((settling, reported) -> {
            if ("link".equals(Thread.currentThread().getName())) {
                reportInside.countDown();
                await(releaseReport, "the report to be released");
            }
            return Objects.equals(settling, reported);
        });
        h.behaviour = (command, context) -> {
            running.countDown();
            await(proceed, "the worker to be told to clear");
            aboutToClear.set(true);
            context.ledger().clearSettling(lounge);
            return new Outcome.Succeeded(false, null);
        };
        CommandId clearing = h.enqueue("lounge", clearsSettling());
        Thread worker = WatchingReports.thread("worker", () -> h.runNext("lounge"), failure);
        Thread link = WatchingReports.thread("link", () -> publishUnderTheLock(lighting), failure);

        worker.start();
        await(running, "the worker to run its command");
        link.start();
        await(reportInside, "the report to be inside the queue lock");
        assertThat(publication.isLocked()).as("the report holds the service's publication lock").isTrue();
        proceed.countDown();
        // WAITING, not TIMED_WAITING: the queue lock is taken with an untimed lock(), so a worker parked at it, and
        // not on a timer or a sleep, is the one that has reached the clear and is queued behind the report.
        WatchingReports.awaitTrue("the worker to wait for the queue lock",
            () -> aboutToClear.get() && worker.getState() == Thread.State.WAITING);
        assertThat(h.desired("lounge", "lighting")).as("the clear has not run yet").isEqualTo("on");
        releaseReport.countDown();
        Bounded.join(worker);
        Bounded.join(link);

        assertThat(failure.get()).isNull();
        assertThat(h.state("lounge").desired()).isNull();
        assertThat(h.state("lounge").reported()).isEqualTo(new Lamp(lighting));
        assertThat(h.outcome(clearing)).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(h.scheduler.pendingTasks()).isZero();
        assertThat(publication.isLocked()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"on", "off"})
    void aClearThatComesBeforeTheReportLeavesNothingDesiredAndTheReportStillShows(String lighting) {
        settling();
        h.behaviour = (command, context) -> {
            context.ledger().clearSettling(lounge);
            return new Outcome.Succeeded(false, null);
        };
        h.enqueue("lounge", clearsSettling());
        h.runNext("lounge");
        assertThat(h.state("lounge").desired()).isNull();

        publishUnderTheLock(lighting);

        assertThat(h.state("lounge").desired()).isNull();
        assertThat(h.state("lounge").reported()).isEqualTo(new Lamp(lighting));
        assertThat(h.scheduler.pendingTasks()).isZero();
    }
}
