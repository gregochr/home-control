package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.platform.core.ramp.Curve;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;

/** What a ramp command is to the queue: a volume command that replaces earlier volume writes and ramps. */
class RampSpecTest {

    private static RampSpec spec(String key, int to) {
        return new RampSpec(new RampRequest(key, Curve.LINEAR, 40, to, 10_000, null, false));
    }

    @Test
    void itIsKnownByItsKeyAndItsFingerprint() {
        assertThat(spec("sleep-1", 10).rampKey()).isEqualTo("sleep-1");
        assertThat(spec("sleep-1", 10).fingerprint()).isEqualTo(spec("sleep-2", 10).fingerprint())
            .isNotEqualTo(spec("sleep-1", 20).fingerprint());
    }

    @Test
    void aSetVolumeCoversAnEarlierSetAndAnEarlierRampButNotAStep() {
        SetVolumeSpec set = new SetVolumeSpec(30, 100);

        assertThat(set.covers(new SetVolumeSpec(10, 100))).isTrue();
        assertThat(set.covers(spec("sleep-1", 10))).isTrue();
        assertThat(set.covers(new VolumeStepSpec(VolumeStepSpec.Direction.UP, 1, 5, 100))).isFalse();
    }

    @Test
    void theProductionExecutorCanBeMadeWithoutRampSettings() {
        try (SonosRig rig = SonosRig.of(1)) {
            assertThat(new SonosExecutor(rig.sonos, rig.states, rig.locks, () -> { })).isNotNull();
        }
    }
}
