package org.gregochr.home.deck.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;

import org.gregochr.home.deck.deck.DeckLayout;
import org.gregochr.home.deck.deck.UnresolvedKeys;
import org.gregochr.home.platform.client.follow.StreamEnvironment;
import org.gregochr.home.platform.client.follow.StreamSettings;
import org.gregochr.home.platform.client.testing.LogCapture;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.testing.FixedRandom;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.ParkingWaiter;
import org.junit.jupiter.api.Test;

/** The lifecycle starts and stops the loops, and stopping something that never started is harmless. */
class StreamLifecycleTest {

    private final ManualScheduler scheduler = new ManualScheduler();

    private StreamLifecycle lifecycle() {
        DeckLayout layout = DeckLayout.parse(new DeckLayout.Raw("http://127.0.0.1:8000", "http://127.0.0.1:1",
            "http://127.0.0.1:2", "deck", Duration.ofSeconds(60), Duration.ofSeconds(15), List.of(), List.of(),
            List.of(), List.of(), "", List.of()));
        StreamEnvironment environment = new StreamEnvironment(scheduler.clock().ticker(),
            scheduler, new ParkingWaiter(scheduler.clock()),
            new FixedRandom(0.5), new LivenessRegistry());
        DeckStreams streams = new DeckStreams(layout, StreamSettings.defaults(), environment);
        UnresolvedKeys keys = new UnresolvedKeys(streams::mirror, layout::resourcePaths,
            scheduler.clock().ticker(), Duration.ofSeconds(60));
        return new StreamLifecycle(streams, keys, scheduler);
    }

    @Test
    void stoppingBeforeStartingIsHarmless() {
        StreamLifecycle lifecycle = lifecycle();

        lifecycle.stop();

        assertThat(lifecycle.isRunning()).isFalse();
    }

    @Test
    void startingAgainAfterAStopIsALoggedNoOpNotAnException() {
        StreamLifecycle lifecycle = lifecycle();
        lifecycle.start();
        lifecycle.stop();

        try (LogCapture log = new LogCapture()) {
            lifecycle.start();

            assertThat(lifecycle.isRunning()).isFalse();
            assertThat(scheduler.pendingTasks()).as("no check was scheduled").isZero();
            assertThat(log.messages()).anyMatch(message -> message.contains("not started again"));
        }
    }

    @Test
    void startingAfterAStopThatNeverFollowedAStartStillStarts() {
        StreamLifecycle lifecycle = lifecycle();
        lifecycle.stop();

        lifecycle.start();

        assertThat(lifecycle.isRunning()).isTrue();
        lifecycle.stop();
    }

    @Test
    void itRunsBetweenStartAndStopAndStopsFirst() {
        StreamLifecycle lifecycle = lifecycle();

        lifecycle.start();
        assertThat(lifecycle.isRunning()).isTrue();
        lifecycle.stop();

        assertThat(lifecycle.isRunning()).isFalse();
        assertThat(lifecycle.getPhase()).isEqualTo(Integer.MAX_VALUE);
    }
}
