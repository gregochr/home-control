package org.gregochr.home.platform.client.follow;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.client.testing.Envelopes;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** What a close says about a loop, and what still reaches the handler after it. */
class StreamCloseTest {

    private static final String SNAPSHOT = Envelopes.frame("run1", 1, Envelopes.snapshot("hue", "run1", 1,
        Envelopes.resource("rooms/lounge", Envelopes.HUE_LIT, "null")));

    private final CountDownLatch entered = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);
    private FollowerRig rig;

    @AfterEach
    void stop() throws Exception {
        release.countDown();
        rig.close();
    }

    /** Holds the handler until released, whatever interrupts its thread, as a slow database write would. */
    private void holdTheHandler() {
        rig.onEvent = event -> {
            entered.countDown();
            boolean released = false;
            boolean interrupted = false;
            while (!released) {
                try {
                    released = release.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        };
    }

    @Test
    void aCloseThatGivesUpOnAHandlerSaysSoAndNothingMoreIsPassedOn() throws Exception {
        rig = FollowerRig.hue();
        holdTheHandler();
        rig.loop.start();
        rig.server.awaitConnection(1).send(SNAPSHOT);
        assertThat(entered.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)).isTrue();

        assertThat(rig.loop.close()).as("the handler is still running").isFalse();
        assertThat(rig.loop.ended()).isFalse();
        release.countDown();
        LoopBench.until("the loop to have ended", () -> rig.loop.ended());

        assertThat(rig.disconnects).hasValue(0);
        assertThat(rig.loop.parked()).as("an ended loop delivers nothing, as a parked one").isTrue();
    }

    @Test
    void aCloseThatWaitsTheLoopOutSaysItHasEndedAfterTheDisconnect() throws Exception {
        rig = FollowerRig.of(LoopBench.patientSettings());
        rig.loop.start();
        rig.server.awaitConnection(1).send(SNAPSHOT);
        rig.awaitAnnouncements(1);
        assertThat(rig.loop.ended()).isFalse();
        assertThat(rig.loop.parked()).isFalse();

        assertThat(rig.loop.close()).isTrue();

        assertThat(rig.loop.ended()).isTrue();
        assertThat(rig.disconnects).hasValue(1);
        assertThat(rig.loop.parked()).isTrue();
    }

    @Test
    void aLoopThatNeverStartedHasEndedOnceClosedAndNotBefore() throws Exception {
        rig = FollowerRig.hue();
        assertThat(rig.loop.ended()).isFalse();

        assertThat(rig.loop.close()).isTrue();

        assertThat(rig.loop.ended()).isTrue();
    }
}
