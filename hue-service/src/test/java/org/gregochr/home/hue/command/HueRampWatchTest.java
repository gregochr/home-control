package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.hue.catalogue.GroupState;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.command.WatchResult;
import org.gregochr.home.platform.core.ramp.Scale;
import org.gregochr.home.platform.core.ramp.Stepping;
import org.gregochr.home.platform.core.state.CancelReason;
import org.junit.jupiter.api.Test;

/** What a report of the group means for a ramp that is running on it: its own echo, or someone else's change. */
class HueRampWatchTest {

    private static final WatchResult EXTERNAL = new WatchResult.Cancel(CancelReason.EXTERNAL_CHANGE);

    private final HueRampWatch watch = new HueRampWatch();

    private static GroupState report(Boolean on, Double brightness, String scene) {
        return new GroupState("id", true, on, brightness, null, scene, null);
    }

    private static double units(double percent) {
        return HueScales.BRIGHTNESS.toUnits(percent);
    }

    /** A ramp whose last two calls aimed at 40 % and 50 %. */
    private static RampViews.Builder armed() {
        return RampViews.linear().armed(units(40), units(50));
    }

    private WatchResult watch(RampView ramp, GroupState reported) {
        return watch.onReport(report(true, 45.0, null), reported, ramp);
    }

    @Test
    void theBandIsTwoPercentOrThreeUnitsWhicheverIsWider() {
        assertThat(HueRampWatch.bandUnits(HueScales.BRIGHTNESS)).isEqualTo(2.0 * 2.54).isGreaterThan(3.0);
    }

    @Test
    void aReportInsideTheLastTwoAimsIsTheRampsOwn() {
        RampView ramp = armed().observed().build();

        assertThat(watch(ramp, report(true, 40.0, null))).isEqualTo(WatchResult.NONE);
        assertThat(watch(ramp, report(true, 50.0, null))).isEqualTo(WatchResult.NONE);
        assertThat(watch(ramp, report(true, 45.0, null))).isEqualTo(WatchResult.NONE);
    }

    @Test
    void aReportJustInsideTheBandAroundTheAimsIsStillTheRampsOwn() {
        RampView ramp = armed().observed().build();

        assertThat(watch(ramp, report(true, 51.9, null))).isEqualTo(WatchResult.NONE);
        assertThat(watch(ramp, report(true, 38.1, null))).isEqualTo(WatchResult.NONE);
    }

    @Test
    void aReportJustOutsideTheBandIsAnExternalChange() {
        RampView ramp = armed().observed().build();

        assertThat(watch(ramp, report(true, 52.1, null))).isEqualTo(EXTERNAL);
        assertThat(watch(ramp, report(true, 37.9, null))).isEqualTo(EXTERNAL);
    }

    @Test
    void aReportWithNoBrightnessIsNotAChange() {
        assertThat(watch(armed().observed().build(), report(true, null, null))).isEqualTo(WatchResult.NONE);
    }

    @Test
    void aSceneBecomingActiveIsAnExternalChange() {
        assertThat(watch.onReport(report(true, 45.0, null), report(true, 45.0, "scene"), armed().observed().build()))
            .isEqualTo(EXTERNAL);
    }

    @Test
    void aSceneThatWasAlreadyActiveIsNotNew() {
        assertThat(watch.onReport(report(true, 45.0, "scene"), report(true, 45.0, "scene"),
            armed().observed().build())).isEqualTo(WatchResult.NONE);
    }

    @Test
    void offAfterAnOnReportHasBeenSeenIsAnExternalChange() {
        assertThat(watch(armed().observed().build(), report(false, 45.0, null))).isEqualTo(EXTERNAL);
    }

    @Test
    void offBeforeAnOnReportHasBeenSeenIsAStaleEventNotAChange() {
        assertThat(watch(armed().build(), report(false, null, null))).isEqualTo(WatchResult.NONE);
    }

    @Test
    void theFirstOnReportIsObservedAndLaterOnesAreNot() {
        assertThat(watch(armed().build(), report(true, 45.0, null))).isEqualTo(WatchResult.OBSERVED);
        assertThat(watch(armed().observed().build(), report(true, 45.0, null))).isEqualTo(WatchResult.NONE);
    }

    @Test
    void aWildBrightnessIsAnExternalChangeEvenBeforeOnHasBeenObserved() {
        assertThat(watch(armed().build(), report(true, 95.0, null))).isEqualTo(EXTERNAL);
    }

    @Test
    void aReportThatIsNotAGroupIsIgnored() {
        assertThat(watch.onReport(null, "bridge", armed().observed().build())).isEqualTo(WatchResult.NONE);
    }

    @Test
    void theBandWidensToThreeUnitsOnAScaleWhereTwoPercentIsLess() {
        assertThat(HueRampWatch.bandUnits(new Scale(1, 0, 100, 1, 1, Stepping.STEPPED, 0))).isEqualTo(3.0);
    }
}
