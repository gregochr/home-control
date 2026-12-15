package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.gregochr.home.hue.catalogue.HueFamilyProjection;
import org.gregochr.home.hue.catalogue.Lighting;
import org.gregochr.home.platform.core.ResourceKey;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** What the snapshot and restore specs say to the planner, and the restore's body rules. */
class SnapshotSpecsTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final HueSpec[] OTHERS = {new OnSpec(null), new OffSpec(null), new ToggleSpec(null),
        new LightSpec(null, 50.0, null, null), new RecallSpec(ResourceKey.of("room_1_scene_1"), RecallMode.ACTIVE,
            null, null), new AllOffSpec(null), new SnapshotSpec(), new RestoreSpec(1)};

    @Test
    void theNamesAreSnapshotAndRestore() {
        assertThat(new SnapshotSpec().name()).isEqualTo("snapshot");
        assertThat(new RestoreSpec(1).name()).isEqualTo("restore");
    }

    @Test
    void aSnapshotHasNoFamilyAndDependsOnLighting() {
        SnapshotSpec snapshot = new SnapshotSpec();
        assertThat(snapshot.family()).isEmpty();
        assertThat(snapshot.dependsOn()).containsExactly(HueFamilyProjection.LIGHTING);
        assertThat(snapshot.readsAtRunTime()).isFalse();
        assertThat(snapshot.staleAfter()).isEmpty();
    }

    @Test
    void aRestoreIsInTheLightingFamilyAndDependsOnNothing() {
        RestoreSpec restore = new RestoreSpec(1);
        assertThat(restore.family()).contains(HueFamilyProjection.LIGHTING);
        assertThat(restore.dependsOn()).isEmpty();
        assertThat(restore.readsAtRunTime()).isFalse();
        assertThat(restore.staleAfter()).isEmpty();
    }

    @Test
    void neitherCoversAnythingAndNeitherEverCombines() {
        for (HueSpec spec : new HueSpec[] {new SnapshotSpec(), new RestoreSpec(1)}) {
            for (HueSpec other : OTHERS) {
                assertThat(spec.covers(other)).as("%s covers %s", spec.name(), other.name()).isFalse();
                assertThat(spec.combineWith(other)).as("%s combines with %s", spec.name(), other.name()).isEmpty();
            }
        }
    }

    @Test
    void aRestoreAndASnapshotAimAtTheValueBeforeThemUnchanged() {
        Object before = new Lighting(true, 40.0, null, "room_1_scene_1");
        assertThat(new RestoreSpec(1).desired(before)).isSameAs(before);
        assertThat(new SnapshotSpec().desired(before)).isSameAs(before);
        assertThat(new RestoreSpec(1).desired(null)).isNull();
    }

    @Test
    void anOffAndARecallCoverARestoreButNothingElseThatSetsLightingDoes() {
        RestoreSpec restore = new RestoreSpec(1);
        assertThat(new OffSpec(null).covers(restore)).isTrue();
        assertThat(new RecallSpec(ResourceKey.of("room_1_scene_1"), RecallMode.ACTIVE, null, null).covers(restore))
            .isTrue();
        assertThat(new OnSpec(null).covers(restore)).isFalse();
        assertThat(new LightSpec(null, 50.0, null, null).covers(restore)).isFalse();
        assertThat(new ToggleSpec(null).covers(restore)).isFalse();
    }

    @Test
    void neitherIsAGroupedLightCall() {
        assertThatIllegalArgumentException().isThrownBy(() -> PutBodies.groupedLight(new SnapshotSpec(), null));
        assertThatIllegalArgumentException().isThrownBy(() -> PutBodies.groupedLight(new RestoreSpec(1), null));
    }

    @Test
    void theRestoreBodyIsOneOfTheTwoFormsAndBothGiveTheSameLength() {
        assertThat(Validation.restore(json("{\"transitionMs\":10000}"))).isEqualTo(10_000);
        assertThat(Validation.restore(json("{\"positionMs\":20000,\"durationMs\":30000}"))).isEqualTo(10_000);
        assertThat(Validation.restore(json("{\"positionMs\":30000,\"durationMs\":30000}"))).isZero();
        assertThat(Validation.restore(json("{\"transitionMs\":0}"))).isZero();
    }

    @Test
    void aLengthOverTheBridgesMaximumIsAccepted() {
        assertThat(Validation.restore(json("{\"transitionMs\":6553501}"))).isEqualTo(6_553_501);
        assertThat(Validation.restore(json("{\"positionMs\":0,\"durationMs\":2147483647}")))
            .isEqualTo(Integer.MAX_VALUE);
    }

    private static JsonNode json(String text) {
        return MAPPER.readTree(text);
    }
}
