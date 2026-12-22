package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.gregochr.home.hue.catalogue.Lighting;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.ramp.Curve;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

/** The grouped-light calls only on, off, all-off, toggle and light make; the other specs never reach one. */
class PutBodiesRulesTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    @Test
    void aSpecThatIsNotAGroupedLightCallIsRefusedByName() {
        assertThatIllegalArgumentException()
            .isThrownBy(() -> PutBodies.groupedLight(new RecallSpec(ResourceKey.of("a_scene"), RecallMode.ACTIVE,
                null, null), null)).withMessage("recall is not a grouped light call");
        assertThatIllegalArgumentException().isThrownBy(() -> PutBodies.groupedLight(new SnapshotSpec(), null))
            .withMessage("snapshot is not a grouped light call");
        assertThatIllegalArgumentException().isThrownBy(() -> PutBodies.groupedLight(new RestoreSpec(5), null))
            .withMessage("restore is not a grouped light call");
        assertThatIllegalArgumentException()
            .isThrownBy(() -> PutBodies.groupedLight(new BrightnessStepSpec(BrightnessStepSpec.Direction.UP, 5, null),
                null)).withMessage("brightness-up is not a grouped light call");
        assertThatIllegalArgumentException().isThrownBy(() -> PutBodies.groupedLight(new RampSpec(
            new RampRequest("evening", Curve.LINEAR, null, 80.0, null, null, 60_000, null, false)), null))
            .withMessage("ramp is not a grouped light call");
    }

    @Test
    void aToggleSendsTheDirectionTheQueueFrozeIntoItsTarget() {
        assertThat(PutBodies.groupedLight(new ToggleSpec(null), Lighting.ofOn(true)))
            .isEqualTo(MAPPER.readTree("{\"on\":{\"on\":true}}"));
        assertThat(PutBodies.groupedLight(new ToggleSpec(null), Lighting.ofOn(false)))
            .isEqualTo(MAPPER.readTree("{\"on\":{\"on\":false}}"));
        assertThat(PutBodies.groupedLight(new ToggleSpec(null), null))
            .isEqualTo(MAPPER.readTree("{\"on\":{\"on\":false}}"));
        assertThat(PutBodies.groupedLight(new ToggleSpec(null), Lighting.EMPTY))
            .isEqualTo(MAPPER.readTree("{\"on\":{\"on\":false}}"));
    }

    @Test
    void onOffAndAllOffSendTheirStateWhateverTheTarget() {
        assertThat(PutBodies.groupedLight(new OnSpec(null), Lighting.ofOn(false)))
            .isEqualTo(MAPPER.readTree("{\"on\":{\"on\":true}}"));
        assertThat(PutBodies.groupedLight(new OffSpec(null), Lighting.ofOn(true)))
            .isEqualTo(MAPPER.readTree("{\"on\":{\"on\":false}}"));
        assertThat(PutBodies.groupedLight(new AllOffSpec(null), Lighting.ofOn(true)))
            .isEqualTo(MAPPER.readTree("{\"on\":{\"on\":false}}"));
    }
}
