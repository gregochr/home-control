package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import java.util.Set;

import org.gregochr.home.hue.catalogue.HueFamilyProjection;
import org.gregochr.home.platform.core.command.RampEffect;
import org.gregochr.home.platform.core.ramp.Curve;
import org.junit.jupiter.api.Test;

/** What a ramp command says about itself to the queue. */
class RampSpecTest {

    private final RampRequest request = new RampRequest("dusk", Curve.CUBIC, 60.0, 0.0, null, null, 60_000, null,
        false);
    private final RampSpec spec = new RampSpec(request);

    @Test
    void itIsNamedRampIsOfTheLightingFamilyAndReadsTheGroupWhenItRuns() {
        assertThat(spec.name()).isEqualTo("ramp");
        assertThat(spec.family()).isEqualTo(Optional.of(HueFamilyProjection.LIGHTING));
        assertThat(spec.dependsOn()).isEqualTo(Set.of(HueFamilyProjection.LIGHTING));
        assertThat(spec.readsAtRunTime()).isTrue();
    }

    @Test
    void itCoversNothingAndNothingItCoversAndAnEarlierRampIsLeftToTheQueue() {
        assertThat(spec.covers(new OnSpec(null))).isFalse();
        assertThat(spec.covers(spec)).isFalse();
        assertThat(spec.onRamp(HueFamilyProjection.LIGHTING)).isSameAs(RampEffect.NONE);
    }

    @Test
    void itCarriesTheKeyAndTheBodysFingerprintAndLeavesDesiredAlone() {
        assertThat(spec.rampKey()).isEqualTo("dusk");
        assertThat(spec.fingerprint()).isEqualTo(request.fingerprint());
        Object before = new Object();
        assertThat(spec.desired(before)).isSameAs(before);
    }
}
