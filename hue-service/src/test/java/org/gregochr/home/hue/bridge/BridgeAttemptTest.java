package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** The first attempt to connect is told once, when it ends: until then nothing of the bridge is known. */
class BridgeAttemptTest {

    private final RecordingListener listener = new RecordingListener();
    private final BridgeHealth health = new BridgeHealth(listener);

    @Test
    void theFirstAttemptIsToldOnceWhetherItCaughtUpOrFailed() {
        assertThat(listener.attempts()).isZero();

        health.attemptEnded();
        health.attemptEnded();
        health.caughtUp();

        assertThat(listener.attempts()).isEqualTo(1);
    }

    @Test
    void catchingUpEndsTheFirstAttemptBeforeTheConnectionEnds() {
        health.caughtUp();

        assertThat(listener.attempts()).isEqualTo(1);
    }
}
