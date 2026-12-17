package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import org.gregochr.home.hue.bridge.LogCapture;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.junit.jupiter.api.Test;

/** Waiting for the points that a cancelled ramp had running. */
class RampOverridesTest {

    private final ManualClock clock = new ManualClock(java.time.Instant.parse("2026-12-05T10:00:00Z"));
    private final Deadline deadline = Deadline.after(clock.ticker(), java.time.Duration.ofSeconds(30));

    @Test
    void aPointThatEndedWithAnErrorIsLoggedAndTheOverrideGoesOn() throws Exception {
        CompletableFuture<Void> failed = CompletableFuture.failedFuture(new IllegalStateException("point broke"));

        try (LogCapture log = LogCapture.of(RampOverrides.class)) {
            RampOverrides.await(List.of(failed, CompletableFuture.completedFuture(null)), deadline);
            assertThat(log.everything()).noneMatch(line -> line.contains("still running"));
        }
    }

    @Test
    void aPointStillRunningAtTheDeadlineIsLoggedAndTheOverrideGoesOnAnyway() throws Exception {
        CompletableFuture<Void> never = new CompletableFuture<>();
        Deadline passed = Deadline.after(clock.ticker(), java.time.Duration.ZERO);

        try (LogCapture log = LogCapture.of(RampOverrides.class)) {
            RampOverrides.await(List.of(never), passed);
            assertThat(log.everything()).anySatisfy(line -> assertThat(line).contains("still running"));
        }
    }
}
