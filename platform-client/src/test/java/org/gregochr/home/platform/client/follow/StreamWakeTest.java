package org.gregochr.home.platform.client.follow;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.gregochr.home.platform.client.testing.Envelopes;
import org.gregochr.home.platform.client.testing.FakeEventServer.Connection;
import org.gregochr.home.platform.client.testing.LogCapture;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Waiter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * That a paused, stopped or hung loop really wakes. The waiters here never time out by themselves, so what is not
 * signalled or interrupted stays asleep. A test that says a waiting loop is woken first waits until the waiter has been
 * entered: that happens under the lock the wait is made with, so a signal sent after it finds the loop waiting.
 */
class StreamWakeTest {

    private static final String RUN = "run1";
    private static final String LOUNGE = Envelopes.resource("rooms/lounge", Envelopes.HUE_LIT, "null");

    /** Wakes only when interrupted. */
    private static final Waiter DEAF = (condition, deadline) -> {
        while (true) {
            condition.await();
        }
    };

    private FollowerRig rig;

    /** Entries of the waiter while the loop is parked by a pause, and while it waits to reconnect. */
    private final Semaphore parkedWaits = new Semaphore(0);
    private final Semaphore reconnectWaits = new Semaphore(0);
    private final AtomicBoolean stopOnWaking = new AtomicBoolean();

    /** Wakes only when signalled. */
    private final Waiter signalled = (condition, deadline) -> {
        if (rig.loop.parked()) {
            parkedWaits.release();
        } else if (rig.disconnects.get() > 0) {
            // A connection's own wait is over once it has been said to be gone, so this is the wait to reconnect.
            reconnectWaits.release();
        }
        condition.await();
        if (stopOnWaking.get()) {
            rig.loop.markStopped();
        }
        return true;
    };

    @AfterEach
    void stop() throws Exception {
        if (rig != null) {
            rig.close();
        }
    }

    private Connection online(Waiter waiter) throws Exception {
        rig = FollowerRig.of(LoopBench.hueSettings(), waiter, () -> { });
        rig.loop.start();
        Connection connection = rig.server.awaitConnection(1);
        connection.send(Envelopes.frame(RUN, 1, Envelopes.snapshot("hue", RUN, 1, LOUNGE)));
        LoopBench.until("the snapshot", () -> !rig.given.isEmpty());
        return connection;
    }

    private static void awaitEntry(Semaphore entries) throws InterruptedException {
        assertThat(entries.tryAcquire(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)).as("the loop waits").isTrue();
    }

    private void pauseUntilItWaits() throws InterruptedException {
        rig.loop.pause();
        awaitEntry(parkedWaits);
    }

    @Test
    void aPauseWakesALoopThatIsWaitingToReconnect() throws Exception {
        Connection connection = online(signalled);
        connection.end();
        awaitEntry(reconnectWaits);

        rig.loop.pause();

        LoopBench.until("the loop to park", rig.loop::parked);
        assertThat(rig.server.requests()).hasSize(1);
    }

    @Test
    void theStopWithoutAnInterruptEndsAnOpenConnectionAndTheLoop() throws Exception {
        online(signalled);

        rig.loop.markStopped();

        LoopBench.until("the loop to end", rig.loop::ended);
        assertThat(rig.server.requests()).hasSize(1);
    }

    @Test
    void theStopWithoutAnInterruptWakesAPausedLoopWhichConnectsNoMore() throws Exception {
        online(signalled);
        pauseUntilItWaits();

        rig.loop.markStopped();

        LoopBench.until("the loop to end", rig.loop::ended);
        assertThat(rig.server.requests()).hasSize(1);
    }

    /** Stopped as it wakes from a pause, by a stop that brings no interrupt: it must not go on to connect. */
    @Test
    void aLoopStoppedAsItIsResumedConnectsNoMore() throws Exception {
        online(signalled);
        pauseUntilItWaits();
        stopOnWaking.set(true);

        rig.loop.resume();

        LoopBench.until("the loop to end", rig.loop::ended);
        assertThat(rig.server.requests()).hasSize(1);
    }

    @Test
    void theInterruptOfACloseIsNotWorthAWarning() throws Exception {
        online(DEAF);
        try (LogCapture log = new LogCapture()) {
            rig.loop.close();

            LoopBench.until("the loop to end", rig.loop::ended);
            assertThat(log.messages()).noneMatch(message -> message.contains("was interrupted"));
        }
    }

    /** A pause parks the loop, which stops counting; once resumed it is watched again. */
    @Test
    void aLoopThatWasPausedAndResumedIsWatchedAgain() throws Exception {
        online(signalled);
        pauseUntilItWaits();
        reconnectWaits.drainPermits();
        rig.loop.resume();
        // The server has the second connection before the loop has noted its headers as progress. Only once the loop
        // waits inside that connection is there nothing left of it to note.
        awaitEntry(reconnectWaits);
        assertThat(rig.server.requests()).hasSize(2);
        assertThat(rig.liveness.evaluate().healthy()).isTrue();

        // Only the clock moves, so nothing runs that could record progress or end the quiet connection.
        rig.clock.advance(Duration.ofSeconds(121));

        assertThat(rig.liveness.evaluate().healthy()).isFalse();
    }

    /**
     * The connection is ended by the idle check, on a thread that is then held before it cancels the body. The loop
     * waits out its join and cancels the body itself.
     */
    @Test
    void aConnectionWhoseEndingHangsIsCancelledByTheLoopItself() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch held = new CountDownLatch(1);
        rig = FollowerRig.of(LoopBench.hueSettings(), signalled, () -> {
            held.countDown();
            try {
                // Longer than the wait below, so that only the loop can have cancelled by then.
                release.await(3 * TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        rig.loop.start();
        Connection connection = rig.server.awaitConnection(1);
        LoopBench.until("the idle watch", () -> rig.scheduler.pendingTasks() > 0);
        Thread idle = Thread.ofPlatform().start(() -> rig.scheduler.advance(Duration.ofSeconds(46)));
        assertThat(held.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS)).isTrue();
        try {
            connection.awaitClientGone();
        } finally {
            release.countDown();
            idle.join(TestPatience.PATIENCE);
        }
    }
}
