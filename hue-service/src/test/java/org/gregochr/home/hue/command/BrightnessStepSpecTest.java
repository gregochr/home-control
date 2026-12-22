package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.hue.command.BrightnessStepSpec.Direction.DOWN;
import static org.gregochr.home.hue.command.BrightnessStepSpec.Direction.UP;

import java.time.Duration;
import java.util.Optional;

import org.gregochr.home.hue.catalogue.HueFamilyProjection;
import org.gregochr.home.hue.catalogue.Lighting;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.command.Combination;
import org.junit.jupiter.api.Test;

/** What a brightness step says to the planner and the queue (STEP-10 3). */
class BrightnessStepSpecTest {

    private static final Lighting LIT = new Lighting(true, 60.0, 300, "scene_1");
    private static final Lighting DARK = new Lighting(false, 60.0, 300, null);

    private static BrightnessStepSpec up(int amount) {
        return new BrightnessStepSpec(UP, amount, null);
    }

    private static BrightnessStepSpec down(int amount) {
        return new BrightnessStepSpec(DOWN, amount, null);
    }

    @Test
    void theNamesSayWhichWay() {
        assertThat(up(5).name()).isEqualTo("brightness-up");
        assertThat(down(5).name()).isEqualTo("brightness-down");
    }

    @Test
    void aStepIsARelativeLightingCommandThatReadsStateAndGoesStaleAfterFiveSeconds() {
        assertThat(up(5).family()).contains(HueFamilyProjection.LIGHTING);
        assertThat(up(5).dependsOn()).containsExactly(HueFamilyProjection.LIGHTING);
        assertThat(up(5).readsAtRunTime()).isTrue();
        assertThat(up(5).staleAfter()).contains(Duration.ofSeconds(5));
        assertThat(up(5).settlesOnApply()).isFalse();
    }

    @Test
    void aStepCoversNothing() {
        for (HueSpec earlier : new HueSpec[] {up(5), down(5), new OnSpec(null), new OffSpec(null),
            new LightSpec(null, 40.0, null, null)}) {
            assertThat(up(5).covers(earlier)).isFalse();
        }
    }

    @Test
    void offRecallAndALightWithABrightnessCoverAStepAndNothingElseDoes() {
        assertThat(new OffSpec(null).covers(up(5))).isTrue();
        assertThat(new RecallSpec(ResourceKey.of("scene_1"), RecallMode.ACTIVE, null, null).covers(down(5)))
            .isTrue();
        assertThat(new LightSpec(null, 40.0, null, null).covers(up(5))).isTrue();
        assertThat(new LightSpec(true, 40.0, 300, null).covers(down(5))).isTrue();
        assertThat(new LightSpec(null, null, 300, null).covers(up(5))).isFalse();
        assertThat(new LightSpec(true, null, null, null).covers(up(5))).isFalse();
        assertThat(new OnSpec(null).covers(up(5))).isFalse();
        assertThat(new RestoreSpec(1).covers(up(5))).isFalse();
        assertThat(new ToggleSpec(null).covers(up(5))).isFalse();
    }

    @Test
    void stepsTheSameWayAddUpAndTheLaterFadeWins() {
        assertThat(new BrightnessStepSpec(UP, 7, 200).combineWith(new BrightnessStepSpec(UP, 5, 800)))
            .contains(new Combination.Merged(new BrightnessStepSpec(UP, 12, 200)));
        assertThat(down(7).combineWith(new BrightnessStepSpec(DOWN, 5, 800)))
            .contains(new Combination.Merged(down(12)));
    }

    @Test
    void aMergedStepIsAtMostTheWholeRange() {
        assertThat(up(60).combineWith(up(41))).contains(new Combination.Merged(up(100)));
        assertThat(up(60).combineWith(up(40))).contains(new Combination.Merged(up(100)));
        assertThat(down(100).combineWith(down(100))).contains(new Combination.Merged(down(100)));
    }

    @Test
    void anUpAndADownNeverCombineAndNorDoesAnythingElse() {
        assertThat(up(5).combineWith(down(5))).isEqualTo(Optional.empty());
        assertThat(down(5).combineWith(up(5))).isEqualTo(Optional.empty());
        assertThat(up(5).combineWith(new OnSpec(null))).isEmpty();
        assertThat(up(5).combineWith(new LightSpec(null, 40.0, null, null))).isEmpty();
    }

    @Test
    void onlyUpFromOffEstablishesItsTargetAndEveryOtherStepCarriesTheStateOver() {
        assertThat(up(5).carriesOver(DARK)).isFalse();
        assertThat(down(5).carriesOver(DARK)).isTrue();
        for (Object before : new Object[] {LIT, null, new Lighting(null, 60.0, null, null)}) {
            assertThat(up(5).carriesOver(before)).isTrue();
            assertThat(down(5).carriesOver(before)).isTrue();
        }
    }

    @Test
    void theSettleTimeoutFollowsTheFade() {
        assertThat(up(5).settleTimeout()).isEmpty();
        assertThat(new BrightnessStepSpec(UP, 5, 800).settleTimeout()).contains(Duration.ofMillis(3800));
    }

    @Test
    void upFromOffAimsAtOnAtTheStep() {
        assertThat(up(7).desired(DARK)).isEqualTo(new Lighting(true, 7.0, null, null));
    }

    @Test
    void downFromOffLeavesThingsAsTheyWere() {
        assertThat(down(7).desired(DARK)).isSameAs(DARK);
    }

    @Test
    void onALitGroupNoLevelIsPredictedAndTheColourTemperatureStays() {
        Lighting expected = new Lighting(true, null, 300, null);
        assertThat(up(7).desired(LIT)).isEqualTo(expected);
        assertThat(down(7).desired(LIT)).isEqualTo(expected);
    }

    @Test
    void anUnknownStateCountsAsOn() {
        Lighting expected = new Lighting(true, null, null, null);
        assertThat(up(7).desired(null)).isEqualTo(expected);
        assertThat(down(7).desired(null)).isEqualTo(expected);
        assertThat(down(7).desired(new Lighting(null, 60.0, null, null))).isEqualTo(expected);
    }
}
