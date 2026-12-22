package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.IntFunction;

import org.gregochr.home.hue.catalogue.HueFamilyProjection;
import org.gregochr.home.hue.catalogue.Lighting;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.command.Combination;
import org.gregochr.home.platform.core.ramp.Curve;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** What each command spec says to the planner: what it covers, combines with, depends on, and aims for. */
class HueSpecsTest {

    private static final ResourceKey SCENE = ResourceKey.of("room_1_scene_1");
    private static final OnSpec ON = new OnSpec(null);
    private static final OffSpec OFF = new OffSpec(null);
    private static final ToggleSpec TOGGLE = new ToggleSpec(null);
    private static final LightSpec BRIGHT = new LightSpec(null, 50.0, null, null);
    private static final LightSpec WARM = new LightSpec(null, null, 300, null);
    private static final RecallSpec RECALL = new RecallSpec(SCENE, RecallMode.ACTIVE, null, null);
    private static final AllOffSpec ALL_OFF = new AllOffSpec(null);

    @Test
    void theNamesAreThoseOfTheEndpoints() {
        assertThat(ON.name()).isEqualTo("on");
        assertThat(OFF.name()).isEqualTo("off");
        assertThat(TOGGLE.name()).isEqualTo("toggle");
        assertThat(BRIGHT.name()).isEqualTo("light");
        assertThat(RECALL.name()).isEqualTo("recall");
        assertThat(ALL_OFF.name()).isEqualTo("all-off");
    }

    @Test
    void everyGroupCommandIsInTheLightingFamilyAndAllOffIsItsOwn() {
        for (HueSpec spec : new HueSpec[] {ON, OFF, TOGGLE, BRIGHT, RECALL}) {
            assertThat(spec.family()).contains(HueFamilyProjection.LIGHTING);
        }
        assertThat(ALL_OFF.family()).contains(HueFamilyProjection.ALL_OFF);
    }

    @Test
    void onlyAToggleDependsOnItsFamilyAndReadsAtRunTime() {
        assertThat(TOGGLE.dependsOn()).containsExactly(HueFamilyProjection.LIGHTING);
        assertThat(TOGGLE.readsAtRunTime()).isTrue();
        for (HueSpec spec : new HueSpec[] {ON, OFF, BRIGHT, RECALL, ALL_OFF}) {
            assertThat(spec.dependsOn()).isEmpty();
            assertThat(spec.readsAtRunTime()).isFalse();
        }
    }

    @Test
    void noCommandGoesStale() {
        for (HueSpec spec : new HueSpec[] {ON, OFF, TOGGLE, BRIGHT, RECALL, ALL_OFF}) {
            assertThat(spec.staleAfter()).isEmpty();
        }
    }

    @Test
    void theTransitionIsKept() {
        assertThat(new OnSpec(400).transitionMs()).isEqualTo(400);
        assertThat(new LightSpec(null, 1.0, null, 7).transitionMs()).isEqualTo(7);
        assertThat(new RecallSpec(SCENE, RecallMode.STATIC, null, 9).transitionMs()).isEqualTo(9);
        assertThat(ALL_OFF.transitionMs()).isNull();
    }

    // ---- settle timeout ----

    private static List<IntFunction<HueSpec>> transitionSpecs() {
        return List.of(ms -> new LightSpec(null, 50.0, null, ms), ms -> new OnSpec(ms), ms -> new OffSpec(ms),
            ms -> new RecallSpec(SCENE, RecallMode.ACTIVE, null, ms), ms -> new AllOffSpec(ms),
            ms -> new ToggleSpec(ms), ms -> new BrightnessStepSpec(BrightnessStepSpec.Direction.UP, 5, ms));
    }

    @Test
    void aRestoreSettlesOnApplySoItHoldsNothingAfterItSucceeds() {
        assertThat(new RestoreSpec(10_000).settlesOnApply()).isTrue();
        assertThat(new RestoreSpec(10_000).settleTimeout()).isEmpty();
    }

    @Test
    void aSpecWithNoTransitionHasNoSettleTimeoutOfItsOwn() {
        for (HueSpec spec : new HueSpec[] {ON, OFF, BRIGHT, RECALL, ALL_OFF, TOGGLE}) {
            assertThat(spec.settleTimeout()).isEmpty();
        }
    }

    @Test
    void aZeroMillisecondTransitionStillSettlesAfterThreeSeconds() {
        for (IntFunction<HueSpec> make : transitionSpecs()) {
            assertThat(make.apply(0).settleTimeout()).contains(Duration.ofSeconds(3));
        }
    }

    @Test
    void aSpecWithATransitionSettlesAfterTheTransitionPlusThreeSeconds() {
        for (IntFunction<HueSpec> make : transitionSpecs()) {
            assertThat(make.apply(10_000).settleTimeout()).contains(Duration.ofSeconds(13));
            assertThat(make.apply(1).settleTimeout()).contains(Duration.ofMillis(3001));
        }
    }

    @Test
    void theSettleTimeoutIsCappedAtSixtySecondsExactlyAtTheBoundary() {
        for (IntFunction<HueSpec> make : transitionSpecs()) {
            assertThat(make.apply(56_999).settleTimeout()).contains(Duration.ofMillis(59_999));
            assertThat(make.apply(57_000).settleTimeout()).contains(Duration.ofSeconds(60));
            assertThat(make.apply(57_001).settleTimeout()).contains(Duration.ofSeconds(60));
            assertThat(make.apply(Integer.MAX_VALUE).settleTimeout()).contains(Duration.ofSeconds(60));
        }
    }

    @Test
    void aLightDesiredCarriesTheRequestedMirekAndKeepsTheEarlierOne() {
        assertThat(WARM.desired(null)).isEqualTo(new Lighting(true, null, 300, null));
        assertThat(BRIGHT.desired(new Lighting(true, 10.0, 250, null)))
            .isEqualTo(new Lighting(true, 50.0, 250, null));
        assertThat(WARM.desired(new Lighting(true, 10.0, 250, "x"))).isEqualTo(new Lighting(true, 10.0, 300, null));
    }

    // ---- covers ----

    @Test
    void anOffCoversEveryEarlierCommand() {
        for (HueSpec earlier : new HueSpec[] {ON, OFF, TOGGLE, BRIGHT, RECALL}) {
            assertThat(OFF.covers(earlier)).isTrue();
        }
    }

    @Test
    void anOnCoversEarlierOnsAndOffsOnly() {
        assertThat(ON.covers(ON)).isTrue();
        assertThat(ON.covers(OFF)).isTrue();
        assertThat(ON.covers(BRIGHT)).isFalse();
        assertThat(ON.covers(TOGGLE)).isFalse();
        assertThat(ON.covers(RECALL)).isFalse();
    }

    @Test
    void aToggleCoversNothing() {
        for (HueSpec earlier : new HueSpec[] {ON, OFF, TOGGLE, BRIGHT, RECALL}) {
            assertThat(TOGGLE.covers(earlier)).isFalse();
        }
    }

    @Test
    void aLightCoversAnEarlierLightWhoseFieldsItAllSets() {
        assertThat(BRIGHT.covers(new LightSpec(null, 10.0, null, null))).isTrue();
        assertThat(BRIGHT.covers(WARM)).isFalse();
        assertThat(new LightSpec(null, 50.0, 300, null).covers(WARM)).isTrue();
        assertThat(new LightSpec(null, 50.0, 300, null).covers(BRIGHT)).isTrue();
        assertThat(new LightSpec(true, 50.0, 300, null).covers(new LightSpec(true, null, null, null))).isTrue();
        assertThat(BRIGHT.covers(new LightSpec(true, null, null, null))).isFalse();
        assertThat(BRIGHT.covers(ON)).isFalse();
        assertThat(BRIGHT.covers(OFF)).isFalse();
    }

    @Test
    void aRecallCoversEarlierOnsLightsAndRecallsButNotOffsOrToggles() {
        assertThat(RECALL.covers(ON)).isTrue();
        assertThat(RECALL.covers(BRIGHT)).isTrue();
        assertThat(RECALL.covers(RECALL)).isTrue();
        assertThat(RECALL.covers(OFF)).isFalse();
        assertThat(RECALL.covers(TOGGLE)).isFalse();
    }

    @Test
    void aRecallCoversAnEarlierRampButNotASnapshot() {
        assertThat(RECALL.covers(new RampSpec(new RampRequest("k", Curve.LINEAR, null, 80.0, null, null, 60_000,
            null, false)))).isTrue();
        assertThat(RECALL.covers(new SnapshotSpec())).isFalse();
    }

    @Test
    void anAllOffCoversOnlyEarlierAllOffs() {
        assertThat(ALL_OFF.covers(ALL_OFF)).isTrue();
        assertThat(ALL_OFF.covers(OFF)).isFalse();
        assertThat(ALL_OFF.covers(ON)).isFalse();
    }

    // ---- combineWith ----

    private static LightSpec merged(Optional<Combination> combination) {
        assertThat(combination).get().isInstanceOf(Combination.Merged.class);
        return (LightSpec) ((Combination.Merged) combination.get()).spec();
    }

    @Test
    void twoTogglesCancelOut() {
        assertThat(TOGGLE.combineWith(TOGGLE)).get().isInstanceOf(Combination.CancelOut.class);
        assertThat(TOGGLE.combineWith(ON)).isEmpty();
        assertThat(TOGGLE.combineWith(BRIGHT)).isEmpty();
    }

    @Test
    void aLaterLightWinsFieldByFieldAndKeepsItsOwnTransition() {
        LightSpec earlier = new LightSpec(true, 20.0, 400, 1000);
        LightSpec later = new LightSpec(null, 70.0, null, 250);
        assertThat(merged(later.combineWith(earlier))).isEqualTo(new LightSpec(true, 70.0, 400, 250));
    }

    @Test
    void aLightKeepsTheEarlierFieldsItDoesNotSet() {
        assertThat(merged(WARM.combineWith(BRIGHT))).isEqualTo(new LightSpec(null, 50.0, 300, null));
        assertThat(merged(BRIGHT.combineWith(WARM))).isEqualTo(new LightSpec(null, 50.0, 300, null));
    }

    @Test
    void aLightAfterAnOnBecomesALightThatIsOn() {
        assertThat(merged(BRIGHT.combineWith(ON))).isEqualTo(new LightSpec(true, 50.0, null, null));
    }

    @Test
    void anOnAfterALightBecomesALightThatIsOnWithTheOnsTransition() {
        LightSpec light = new LightSpec(null, 50.0, 300, 900);
        assertThat(merged(new OnSpec(100).combineWith(light))).isEqualTo(new LightSpec(true, 50.0, 300, 100));
    }

    @Test
    void otherPairsAreNotCombined() {
        assertThat(ON.combineWith(ON)).isEmpty();
        assertThat(ON.combineWith(OFF)).isEmpty();
        assertThat(OFF.combineWith(ON)).isEmpty();
        assertThat(RECALL.combineWith(ON)).isEmpty();
        assertThat(RECALL.combineWith(BRIGHT)).isEmpty();
        assertThat(ALL_OFF.combineWith(ALL_OFF)).isEmpty();
        assertThat(BRIGHT.combineWith(OFF)).isEmpty();
        assertThat(BRIGHT.combineWith(RECALL)).isEmpty();
    }

    // ---- desired ----

    @Test
    void onAndOffAimAtOnAndOffWhateverCameBefore() {
        assertThat(ON.desired(Lighting.ofOn(false))).isEqualTo(Lighting.ofOn(true));
        assertThat(OFF.desired(Lighting.ofOn(true))).isEqualTo(Lighting.ofOn(false));
        assertThat(ALL_OFF.desired(null)).isEqualTo(Lighting.ofOn(false));
    }

    @Test
    void aToggleAimsAtTheOppositeOfBeforeAndUnknownCountsAsOff() {
        assertThat(TOGGLE.desired(Lighting.ofOn(true))).isEqualTo(Lighting.ofOn(false));
        assertThat(TOGGLE.desired(Lighting.ofOn(false))).isEqualTo(Lighting.ofOn(true));
        assertThat(TOGGLE.desired(null)).isEqualTo(Lighting.ofOn(true));
        assertThat(TOGGLE.desired(Lighting.EMPTY)).isEqualTo(Lighting.ofOn(true));
    }

    @Test
    void aLightAimsAtOnIfItSetsBrightnessOrMirekAndKeepsTheRest() {
        assertThat(BRIGHT.desired(new Lighting(false, 10.0, null, "x")))
            .isEqualTo(new Lighting(true, 50.0, null, null));
        assertThat(WARM.desired(new Lighting(false, 10.0, null, "x"))).isEqualTo(new Lighting(true, 10.0, 300, null));
        assertThat(new LightSpec(true, null, null, null).desired(new Lighting(false, 10.0, null, null)))
            .isEqualTo(new Lighting(true, 10.0, null, null));
        assertThat(BRIGHT.desired(null)).isEqualTo(new Lighting(true, 50.0, null, null));
    }

    @Test
    void aLightWithNothingElseKeepsWhetherItWasOn() {
        assertThat(new LightSpec(null, null, null, 5).desired(new Lighting(false, 10.0, null, null)))
            .isEqualTo(new Lighting(false, 10.0, null, null));
    }

    @Test
    void aRecallAimsAtOnWithTheSceneAsTheActiveScene() {
        assertThat(RECALL.desired(Lighting.ofOn(false))).isEqualTo(new Lighting(true, null, null, "room_1_scene_1"));
    }

    @Test
    void aLightCommandIsNeverOnFalse() {
        assertThatIllegalArgumentException().isThrownBy(() -> new LightSpec(false, null, null, null))
            .withMessageContaining("off command");
    }

    @ParameterizedTest
    @EnumSource(RecallMode.class)
    void everyRecallModeHasItsBridgeAction(RecallMode mode) {
        assertThat(mode.action()).isEqualTo(switch (mode) {
            case ACTIVE -> "active";
            case STATIC -> "static";
            case DYNAMIC -> "dynamic_palette";
        });
    }

    @Test
    void recallModesAreParsedFromTheirWireNames() {
        assertThat(RecallMode.parse("active")).contains(RecallMode.ACTIVE);
        assertThat(RecallMode.parse("static")).contains(RecallMode.STATIC);
        assertThat(RecallMode.parse("dynamic")).contains(RecallMode.DYNAMIC);
        assertThat(RecallMode.parse("dynamic_palette")).isEmpty();
        assertThat(RecallMode.parse("ACTIVE")).isEmpty();
        assertThat(RecallMode.parse(null)).isEmpty();
    }

    @Test
    void theFamiliesDoNotTouchEachOther() {
        assertThat(Set.of(HueFamilyProjection.LIGHTING, HueFamilyProjection.ALL_OFF)).hasSize(2);
    }
}
