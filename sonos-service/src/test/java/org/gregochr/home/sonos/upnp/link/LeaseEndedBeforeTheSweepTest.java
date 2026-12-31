package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.EnumSet;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.device.EventService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * A subscription whose lease has ended, on either clock, vouches for nothing though no sweep has noticed: the host
 * slept, or the wall clock stepped forward (ADR-0025, ADR-0045).
 */
@Timeout(value = 2, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class LeaseEndedBeforeTheSweepTest {

    private static final Duration PAST_THE_LEASE = Duration.ofHours(1);

    private final LossRig rig = new LossRig();

    @AfterEach
    void stop() {
        rig.close();
    }

    /** Moves one clock past the end of every lease and leaves the other, with no timer run. */
    private interface Step {
        void take(LossRig rig);
    }

    static Stream<Named<Step>> eitherClock() {
        Step wall = rig -> {
            long now = rig.clock.ticker().getAsLong();
            rig.clock.tickWith(() -> now);
            rig.clock.jumpTo(rig.clock.instant().plus(PAST_THE_LEASE));
        };
        Step monotonic = rig -> {
            long later = rig.clock.ticker().getAsLong() + PAST_THE_LEASE.toNanos();
            rig.clock.tickWith(() -> later);
        };
        return Stream.of(Named.of("the wall clock", wall), Named.of("the ticker", monotonic));
    }

    /** The first events of the sound and of what plays, taken by the listener and waiting in their lanes. */
    private void sendsFirstEvents() {
        LossSpeaker.sendsFirstEvents(rig.speaker, rig.link.eventPort(), "uuid:FAKE-SID-1", "2", 33,
            EnumSet.of(EventService.AV_TRANSPORT, EventService.RENDERING_CONTROL));
        Eventually.await("the first events to be handed over", rig.link::listenerIdle);
    }

    private long subscribes() {
        return rig.speaker.requests().stream().filter(request -> request.method().equals("SUBSCRIBE")
            && request.headers().containsKey("callback")).count();
    }

    @ParameterizedTest
    @MethodSource("eitherClock")
    void aFirstEventAppliedAfterItsLeaseEndedIsShownAndVouchesForNothingUntilTheNextSubscription(Step step) {
        assertThat(rig.room().unknown().names()).contains("playback", "volume");
        long before = subscribes();
        sendsFirstEvents();
        step.take(rig);

        rig.gate.drain();

        assertThat(rig.room().volume()).isEqualTo(33);
        assertThat(rig.room().track().title()).isEqualTo("Track 2");
        assertThat(rig.room().unknown().names()).contains("playback", "volume");

        rig.advance(Duration.ofMinutes(2));
        assertThat(subscribes()).as("the sweep subscribes again").isGreaterThan(before);
        sendsFirstEvents();
        rig.gate.drain();

        assertThat(rig.room().unknown().names()).doesNotContain("playback", "volume");
    }
}
