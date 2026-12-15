package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.hue.catalogue.Lighting;
import org.gregochr.home.platform.core.command.Combination;
import org.junit.jupiter.api.Test;

/** Every combination of set and unset fields for the covering and merging of two light commands. */
class LightSpecRulesTest {

    /** Each of on, brightness and mirek set or not, with values that differ between the earlier and the later. */
    private static List<LightSpec> everyShape(boolean later) {
        List<LightSpec> shapes = new ArrayList<>();
        for (int bits = 1; bits < 8; bits++) {
            Boolean on = (bits & 1) != 0 ? Boolean.TRUE : null;
            Double brightness = (bits & 2) != 0 ? (later ? 70.0 : 20.0) : null;
            Integer mirek = (bits & 4) != 0 ? (later ? 250 : 400) : null;
            shapes.add(new LightSpec(on, brightness, mirek, later ? 250 : 1000));
        }
        shapes.add(new LightSpec(null, null, null, null));
        return shapes;
    }

    @Test
    void aLightCoversAnEarlierLightExactlyWhenItSetsEveryFieldTheEarlierSet() {
        for (LightSpec earlier : everyShape(false)) {
            for (LightSpec later : everyShape(true)) {
                boolean expected = (earlier.on() == null || later.on() != null)
                    && (earlier.brightness() == null || later.brightness() != null)
                    && (earlier.mirek() == null || later.mirek() != null);
                assertThat(later.covers(earlier)).as("%s covers %s", later, earlier).isEqualTo(expected);
            }
        }
    }

    @Test
    void aLightNeverCoversAnythingButALight() {
        LightSpec light = new LightSpec(true, 50.0, 300, null);
        assertThat(light.covers(new OnSpec(null))).isFalse();
        assertThat(light.covers(new OffSpec(null))).isFalse();
        assertThat(light.covers(new ToggleSpec(null))).isFalse();
        assertThat(light.covers(new AllOffSpec(null))).isFalse();
        assertThat(light.covers(new SnapshotSpec())).isFalse();
        assertThat(light.covers(new RestoreSpec(1))).isFalse();
    }

    @Test
    void mergingTakesTheLaterFieldWhereItIsSetAndTheEarlierOneWhereItIsNot() {
        for (LightSpec earlier : everyShape(false)) {
            for (LightSpec later : everyShape(true)) {
                Boolean on = later.on() != null ? later.on() : earlier.on();
                Double brightness = later.brightness() != null ? later.brightness() : earlier.brightness();
                Integer mirek = later.mirek() != null ? later.mirek() : earlier.mirek();
                LightSpec expected = new LightSpec(on, brightness, mirek, later.transitionMs());
                assertThat(later.combineWith(earlier)).as("%s after %s", later, earlier)
                    .contains(new Combination.Merged(expected));
            }
        }
    }

    @Test
    void anOnAfterALightKeepsTheLightsFieldsAndTakesTheOnsTransition() {
        for (LightSpec light : everyShape(false)) {
            assertThat(new OnSpec(33).combineWith(light)).contains(new Combination.Merged(
                new LightSpec(true, light.brightness(), light.mirek(), 33)));
        }
    }

    @Test
    void aLightAfterAnOnTurnsOnAndKeepsItsOwnFields() {
        for (LightSpec light : everyShape(true)) {
            assertThat(light.combineWith(new OnSpec(5))).contains(new Combination.Merged(
                new LightSpec(true, light.brightness(), light.mirek(), light.transitionMs())));
        }
    }

    @Test
    void aLightAfterAnythingElseDoesNotCombine() {
        LightSpec light = new LightSpec(null, 50.0, null, null);
        assertThat(light.combineWith(new OffSpec(null))).isEmpty();
        assertThat(light.combineWith(new ToggleSpec(null))).isEmpty();
        assertThat(light.combineWith(new AllOffSpec(null))).isEmpty();
        assertThat(light.combineWith(new SnapshotSpec())).isEmpty();
        assertThat(light.combineWith(new RestoreSpec(1))).isEmpty();
    }

    @Test
    void aLightDesiresOnWhenItSetsOnBrightnessOrMirekElseWhatWasAndKeepsTheBrightnessItDoesNotSet() {
        Lighting off = new Lighting(false, 10.0, null, null);
        assertThat(new LightSpec(true, null, null, null).desired(off))
            .isEqualTo(new Lighting(true, 10.0, null, null));
        assertThat(new LightSpec(null, null, 300, null).desired(off))
            .isEqualTo(new Lighting(true, 10.0, 300, null));
        assertThat(new LightSpec(null, 80.0, null, null).desired(off))
            .isEqualTo(new Lighting(true, 80.0, null, null));
    }
}
