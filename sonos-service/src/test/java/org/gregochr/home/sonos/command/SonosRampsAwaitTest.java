package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;

/** A cancel for a command that writes a ramped room is waited for, but never forever and never with a failure. */
class SonosRampsAwaitTest {

    @Test
    void aCancelThatHasLandedIsWaitedForNoLonger() {
        assertThatCode(() -> SonosRamps.await(CompletableFuture.completedFuture(null), Duration.ofSeconds(1)))
            .doesNotThrowAnyException();
    }

    @Test
    void aCancelThatFailedIsLoggedAndTheCommandGoesOn() {
        CompletableFuture<Void> failed = CompletableFuture.failedFuture(new IllegalStateException("queue gone"));

        assertThatCode(() -> SonosRamps.await(failed, Duration.ofSeconds(1))).doesNotThrowAnyException();
    }

    @Test
    void aCancelThatNeverLandsIsGivenUpOnAfterTheBound() {
        CompletableFuture<Void> never = new CompletableFuture<>();

        assertThatCode(() -> SonosRamps.await(never, Duration.ofMillis(1))).doesNotThrowAnyException();
    }

    @Test
    void theBoundOnWaitingForACancelIsTheLimitOfOneDeviceCall() {
        assertThat(SonosRamps.CANCEL_WAIT).isEqualTo(Run.CALL_LIMIT).isEqualTo(Duration.ofSeconds(5));
    }
}
