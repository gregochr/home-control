package org.gregochr.home.deck.events;

import static org.assertj.core.api.Assertions.assertThat;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.gregochr.home.deck.testing.Envelopes;
import org.gregochr.home.deck.testing.FakeEventServer.Connection;
import org.gregochr.home.deck.testing.LogCapture;
import org.gregochr.home.platform.core.testing.Stubborn;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.deck.testing.FakeEventServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** How a loop stops: closing it, stopping it without an interrupt, and a thread that will not end. */
class StreamStopTest {

    private static final String RUN = "run1";
    private static final String LOUNGE = Envelopes.resource("rooms/lounge", Envelopes.HUE_LIT, "null");

    private StreamRig rig;

    @AfterEach
    void stop() throws Exception {
        if (rig != null) {
            rig.close();
        }
    }

    private static Duration seconds(long count) {
        return Duration.ofSeconds(count);
    }

    private static String hueSnapshot() {
        return Envelopes.frame(RUN, 1, Envelopes.snapshot("hue", RUN, 1, LOUNGE));
    }

    private Connection online(StreamRig started) throws Exception {
        rig = started;
        rig.loop.start();
        Connection connection = rig.server.awaitConnection(1);
        StreamRig.until("the idle watch to be scheduled", () -> rig.scheduler.pendingTasks() > 0);
        connection.send(hueSnapshot());
        rig.awaitAnnouncements(1);
        return connection;
    }

    @Test
    void closingALoopWaitsForItsThreadAndDoesNotCallItAFailure() throws Exception {
        try (LogCapture log = new LogCapture()) {
            online(StreamRig.hue());

            rig.loop.close();

            assertThat(Thread.getAllStackTraces().keySet()).noneMatch(thread -> thread.isAlive()
                && thread.getName().equals("deck-events-hue"));
            assertThat(log.messages()).noneMatch(message -> message.contains("is down"));
            assertThat(log.messages()).noneMatch(message -> message.contains("something other than a close"));
            assertThat(log.messages()).noneMatch(message -> message.contains("did not stop"));
        }
    }

    @Test
    void aStopEndsAJoinThatIsStillWaitingEvenIfNoInterruptEverComes() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        try (LogCapture log = new LogCapture()) {
            rig = StreamRig.hue();
            rig.hold = release;
            rig.loop.start();
            Connection connection = rig.server.awaitConnection(1);
            StreamRig.until("the idle watch to be scheduled", () -> rig.scheduler.pendingTasks() > 0);
            connection.send(hueSnapshot());
            rig.awaitAnnouncements(1);
            rig.scheduler.advance(seconds(45));
            StreamRig.until("the join to give up once", () -> log.messages().stream()
                .anyMatch(message -> message.contains("did not stop within")));

            Thread loopThread = Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.isAlive() && thread.getName().equals("deck-events-hue")).findFirst()
                .orElseThrow();

            rig.loop.markStopped();

            // The held listener lets go only after TestPatience.SOCKET, so a thread that ends within 5 s (not
            // patience: it must stay well under the hold) ended because of the stop (one join round is 300 ms),
            // not because the old connection finally let go.
            loopThread.join(Duration.ofSeconds(5));
            assertThat(loopThread.isAlive()).as("the loop thread ended although the old connection is stuck")
                .isFalse();
        } finally {
            release.countDown();
        }
    }

    @Test
    void theLoopThreadIsADaemonSoItNeverKeepsTheProcessAlive() throws Exception {
        online(StreamRig.hue());

        assertThat(Thread.getAllStackTraces().keySet().stream()
            .filter(thread -> thread.getName().equals("deck-events-hue") && thread.isAlive()))
            .isNotEmpty().allMatch(Thread::isDaemon);
    }

    @Test
    void closingInterruptsALoopThatIsWaitingForResponseHeaders() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        try (LogCapture log = new LogCapture()) {
            StreamSettings patient = new StreamSettings(Duration.ofMillis(300), seconds(30), Duration.ofMillis(300),
                seconds(45), seconds(1), seconds(30), seconds(1), seconds(30), seconds(60), seconds(10),
                seconds(120), 1_048_576L, 1_000);
            rig = new StreamRig(ServiceName.HUE, patient);
            rig.server.script(rig.server.holdHeaders(release));
            rig.loop.start();
            rig.server.awaitRequest(1);

            rig.loop.close();

            assertThat(log.messages()).noneMatch(message -> message.contains("did not stop within"));
        } finally {
            release.countDown();
        }
    }

    @Test
    void aThreadThatWillNotStopIsReportedByTheCloseThatCouldNotWaitForIt() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Runnable stuck = () -> {
            entered.countDown();
            Stubborn.spinUntil(() -> release.getCount() == 0);
        };
        try (LogCapture log = new LogCapture()) {
            rig = new StreamRig(ServiceName.HUE, StreamRig.settings(Duration.ofMillis(300), 1_048_576L, 1_000),
                uri -> uri, null, stuck);
            rig.server.script(FakeEventServer.status(500, null));
            rig.loop.start();
            assertThat(entered.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)).isTrue();

            rig.loop.close();

            assertThat(log.messages()).anyMatch(message -> message.contains("stream thread did not stop within"));
        } finally {
            release.countDown();
        }
    }
}
