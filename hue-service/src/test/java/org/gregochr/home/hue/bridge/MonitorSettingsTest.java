package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.testing.AdvancingWaiter;
import org.gregochr.home.platform.core.testing.FixedRandom;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.time.Waiter;
import org.junit.jupiter.api.Test;

/** The settings and environment records of the monitor: the defaults, and every value checked. */
class MonitorSettingsTest {

    private static final Duration ONE = Duration.ofSeconds(1);

    private static StreamSettings stream(int buffer, Duration initial, Duration max, Duration reset, Duration slice,
            Duration limit, Duration join) {
        return new StreamSettings(buffer, initial, max, reset, slice, limit, join);
    }

    @Test
    void theStreamDefaultsArePlan63() {
        StreamSettings defaults = StreamSettings.defaults();

        assertThat(defaults.bufferSize()).isEqualTo(1_000);
        assertThat(defaults.backoffInitial()).isEqualTo(ONE);
        assertThat(defaults.backoffMax()).isEqualTo(Duration.ofSeconds(60));
        assertThat(defaults.backoffResetAfter()).isEqualTo(Duration.ofSeconds(60));
        assertThat(defaults.livenessLimit()).isEqualTo(Duration.ofSeconds(60));
        assertThat(defaults.progressSlice()).isPositive();
        assertThat(defaults.joinTimeout()).isPositive();
    }

    @Test
    void theMonitorDefaultsProbeEvery30SecondsAndReconcileEveryFiveMinutes() {
        MonitorSettings defaults = MonitorSettings.defaults();

        assertThat(defaults.probePeriod()).isEqualTo(Duration.ofSeconds(30));
        assertThat(defaults.reconcilePeriod()).isEqualTo(Duration.ofMinutes(5));
        assertThat(defaults.stream()).isEqualTo(StreamSettings.defaults());
    }

    @Test
    void aBufferOfZeroOrLessIsRefused() {
        assertThatThrownBy(() -> stream(0, ONE, ONE, ONE, ONE, ONE, ONE)).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("bufferSize");
        assertThatThrownBy(() -> stream(-1, ONE, ONE, ONE, ONE, ONE, ONE))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(stream(1, ONE, ONE, ONE, ONE, ONE, ONE).bufferSize()).isEqualTo(1);
    }

    @Test
    void everyStreamDurationMustBePositive() {
        assertThatThrownBy(() -> stream(1, Duration.ZERO, ONE, ONE, ONE, ONE, ONE))
            .hasMessageContaining("backoffInitial");
        assertThatThrownBy(() -> stream(1, ONE, Duration.ZERO, ONE, ONE, ONE, ONE)).hasMessageContaining("backoffMax");
        assertThatThrownBy(() -> stream(1, ONE, ONE, Duration.ZERO, ONE, ONE, ONE))
            .hasMessageContaining("backoffResetAfter");
        assertThatThrownBy(() -> stream(1, ONE, ONE, ONE, Duration.ZERO, ONE, ONE))
            .hasMessageContaining("progressSlice");
        assertThatThrownBy(() -> stream(1, ONE, ONE, ONE, ONE, Duration.ZERO, ONE))
            .hasMessageContaining("livenessLimit");
        assertThatThrownBy(() -> stream(1, ONE, ONE, ONE, ONE, ONE, Duration.ZERO))
            .hasMessageContaining("joinTimeout");
        assertThatThrownBy(() -> stream(1, ONE.negated(), ONE, ONE, ONE, ONE, ONE))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theMonitorNeedsStreamSettingsAndPositivePeriods() {
        StreamSettings stream = StreamSettings.defaults();

        assertThatThrownBy(() -> new MonitorSettings(null, ONE, ONE)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new MonitorSettings(stream, Duration.ZERO, ONE)).hasMessageContaining("probePeriod");
        assertThatThrownBy(() -> new MonitorSettings(stream, ONE, Duration.ZERO))
            .hasMessageContaining("reconcilePeriod");
        assertThatThrownBy(() -> new MonitorSettings(stream, ONE.negated(), ONE))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(new MonitorSettings(stream, ONE, ONE).probePeriod()).isEqualTo(ONE);
    }

    @Test
    void theEnvironmentRefusesAnythingMissing() {
        ManualScheduler scheduler = new ManualScheduler();
        LivenessRegistry liveness = new LivenessRegistry();
        Waiter waiter = new AdvancingWaiter(scheduler.clock());
        FixedRandom random = new FixedRandom(0.5);

        assertThatThrownBy(() -> new MonitorEnvironment(null, waiter, random, scheduler, liveness))
            .hasMessageContaining("ticker");
        assertThatThrownBy(() -> new MonitorEnvironment(scheduler.clock().ticker(), null, random, scheduler, liveness))
            .hasMessageContaining("waiter");
        assertThatThrownBy(() -> new MonitorEnvironment(scheduler.clock().ticker(), waiter, null, scheduler, liveness))
            .hasMessageContaining("random");
        assertThatThrownBy(() -> new MonitorEnvironment(scheduler.clock().ticker(), waiter, random, null, liveness))
            .hasMessageContaining("scheduler");
        assertThatThrownBy(() -> new MonitorEnvironment(scheduler.clock().ticker(), waiter, random, scheduler, null))
            .hasMessageContaining("liveness");
        assertThat(new MonitorEnvironment(scheduler.clock().ticker(), waiter, random, scheduler, liveness).ticker())
            .isSameAs(scheduler.clock().ticker());
    }
}
