package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.gregochr.home.hue.catalogue.Lighting;
import org.gregochr.home.platform.core.ResourceKey;
import org.junit.jupiter.api.Test;

/** The bodies the executor puts, built without a bridge. */
class PutBodiesTest {

    @Test
    void aRecallIsNotAGroupedLightCall() {
        RecallSpec recall = new RecallSpec(ResourceKey.of("room_1_scene_1"), RecallMode.ACTIVE, null, null);
        assertThatIllegalArgumentException().isThrownBy(() -> PutBodies.groupedLight(recall, null))
            .withMessageContaining("recall");
    }

    /**
     * Each of the three arms of the pattern switch's shared case re-checks the type with {@code instanceof} in the
     * compiled code, so each is its own path: a mutant on one of them sends that spec to a {@code MatchException}.
     */
    @Test
    void aSnapshotIsNotAGroupedLightCallEither() {
        assertThatIllegalArgumentException().isThrownBy(() -> PutBodies.groupedLight(new SnapshotSpec(), null))
            .withMessageContaining("snapshot");
    }

    @Test
    void aRestoreIsNotAGroupedLightCallEither() {
        assertThatIllegalArgumentException().isThrownBy(() -> PutBodies.groupedLight(new RestoreSpec(1000), null))
            .withMessageContaining("restore");
    }

    @Test
    void aLightThatNamesNothingButATransitionPutsOnlyTheTransition() {
        assertThat(PutBodies.groupedLight(new LightSpec(null, null, null, 500), null).toString())
            .isEqualTo("{\"dynamics\":{\"duration\":500}}");
    }

    @Test
    void aToggleGoesTheWayTheFrozenTargetSays() {
        assertThat(PutBodies.groupedLight(new ToggleSpec(null), Lighting.ofOn(true)).toString())
            .isEqualTo("{\"on\":{\"on\":true}}");
        assertThat(PutBodies.groupedLight(new ToggleSpec(null), null).toString())
            .isEqualTo("{\"on\":{\"on\":false}}");
    }
}
