package org.gregochr.home.platform.client.follow;

import static org.assertj.core.api.Assertions.assertThat;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.gregochr.home.platform.client.testing.Envelopes;
import org.gregochr.home.platform.client.testing.FakeEventServer.Connection;
import org.gregochr.home.platform.client.testing.LogCapture;
import org.gregochr.home.platform.core.testing.Stubborn;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.client.testing.FakeEventServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** How a loop stops: closing it, stopping it without an interrupt, and a thread that will not end. */
class StreamStopTest {

    private static final String RUN = "run1";
    private static final String LOUNGE = Envelopes.resource("rooms/lounge", Envelopes.HUE_LIT, "null");

    private FollowerRig rig;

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

    private Connection online(FollowerRig started) throws Exception {
        rig = started;
        rig.loop.start();
        Connection connection = rig.server.awaitConnection(1);
        FollowerRig.until("the idle watch to be scheduled", () -> rig.scheduler.pendingTasks() > 0);
        connection.send(hueSnapshot());
        rig.awaitAnnouncements(1);
        return connection;
    }

    @Test
    void closingALoopWaitsForItsThreadAndDoesNotCallItAFailure() throws Exception {
        try (LogCapture log = new LogCapture()) {
            online(FollowerRig.of(LoopBench.patientSettings()));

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
            rig = FollowerRig.hue();
            rig.hold = release;
            rig.loop.start();
            Connection connection = rig.server.awaitConnection(1);
            FollowerRig.until("the idle watch to be scheduled", () -> rig.scheduler.pendingTasks() > 0);
            connection.send(hueSnapshot());
            rig.awaitAnnouncements(1);
            rig.scheduler.advance(seconds(45));
            FollowerRig.until("the join to give up once", () -> log.messages().stream()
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
        online(FollowerRig.hue());

        assertThat(Thread.getAllStackTraces().keySet().stream()
            .filter(thread -> thread.getName().equals("deck-events-hue") && thread.isAlive()))
            .isNotEmpty().allMatch(Thread::isDaemon);
    }

    @Test
    void closingInterruptsALoopThatIsWaitingForResponseHeaders() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        try (LogCapture log = new LogCapture()) {
            StreamSettings patient = new StreamSettings(Duration.ofMillis(300), seconds(30), TestPatience.SOCKET,
                seconds(45), seconds(1), seconds(30), seconds(1), seconds(30), seconds(60), seconds(10),
                seconds(120), 1_048_576L);
            rig = FollowerRig.of(patient);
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
            rig = FollowerRig.of(FollowerRig.settings(Duration.ofMillis(300), 1_048_576L), null, stuck);
            rig.server.script(FakeEventServer.status(500, null));
            rig.loop.start();
            assertThat(entered.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)).isTrue();

            rig.loop.close();

            assertThat(log.messages()).anyMatch(message -> message.contains("stream thread did not stop within"));
        } finally {
            release.countDown();
        }
    }
    @Test
    void closingALoopShutsItsHttpClientDown() throws Exception {
        List<Thread> others = selectors();
        online(FollowerRig.of(LoopBench.patientSettings()));
        List<Thread> own = selectors().stream().filter(thread -> !others.contains(thread)).toList();
        assertThat(own).isNotEmpty();

        rig.loop.close();

        LoopBench.until("the client's selector thread to end", () -> own.stream().noneMatch(Thread::isAlive));
    }

    /** The one thread each HTTP client has for its sockets, which ends when the client is shut down. */
    private static List<Thread> selectors() {
        return Thread.getAllStackTraces().keySet().stream()
            .filter(thread -> thread.getName().endsWith("-SelectorManager")).toList();
    }
    @Test
    void aLoopThatWasNeverStartedIsNotCalledStuck() throws Exception {
        rig = FollowerRig.hue();

        rig.clock.advance(seconds(121));

        assertThat(rig.liveness.evaluate().healthy()).isTrue();
    }

    @Test
    void aLoopThatHasBeenStoppedIsNotCalledStuck() throws Exception {
        online(FollowerRig.of(LoopBench.patientSettings()));
        rig.loop.close();

        rig.clock.advance(seconds(121));

        assertThat(rig.liveness.evaluate().healthy()).isTrue();
    }
}
