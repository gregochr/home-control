package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.atomic.AtomicLong;

import org.gregochr.home.hue.catalogue.GroupState;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.command.WatchResult;
import org.gregochr.home.platform.core.ramp.Curve;
import org.gregochr.home.platform.core.ramp.RampPlan;
import org.gregochr.home.platform.core.ramp.Scale;
import org.gregochr.home.platform.core.ramp.Stepping;
import org.gregochr.home.platform.core.state.CancelReason;
import org.junit.jupiter.api.Test;

/** What a report of the group means for a ramp that is running on it: its own echo, or someone else's change. */
class HueRampWatchTest {

    private static final WatchResult EXTERNAL = new WatchResult.Cancel(CancelReason.EXTERNAL_CHANGE);

    private static final long SECOND = RampViews.SECOND;
    private static final long START = RampViews.START_TICK;

    private final AtomicLong now = new AtomicLong(RampViews.NOW_TICK);
    private final HueRampWatch watch = new HueRampWatch(now::get);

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

    /** A wake ramp (a minute a glide): calls made at 0, 60 and 120 s have glides that end a minute on. */
    private static RampViews.Builder wake(double... aims) {
        RampViews.Builder builder = RampViews.linear();
        for (int call = 0; call < aims.length; call++) {
            builder.landed(units(aims[call]), START + (call + 1) * 60 * SECOND, 60 * SECOND);
        }
        return builder.observed();
    }

    private WatchResult at(double second, RampView ramp, double brightness) {
        now.set(START + (long) (second * SECOND));
        return watch(ramp, report(true, brightness, null));
    }

    @Test
    void aReportLaggingByMostOfThePreviousGlideAfterTheNextCallLandsIsTheRampsOwn() {
        RampView ramp = wake(11, 21, 31).build();

        assertThat(at(120.1, ramp, 17.0)).as("check 2 on the hardware: 17.0 % while gliding 11 to 21 %")
            .isEqualTo(WatchResult.NONE);
    }

    @Test
    void aReportBelowTheOldestGlideInReachOrAboveTheLastAimIsAnOutsideChange() {
        RampView ramp = wake(11, 21, 31).build();

        assertThat(at(120.1, ramp, 8.0)).isEqualTo(EXTERNAL);
        assertThat(at(120.1, ramp, 33.5)).isEqualTo(EXTERNAL);
        assertThat(at(120.1, ramp, 9.1)).isEqualTo(WatchResult.NONE);
        assertThat(at(120.1, ramp, 32.9)).isEqualTo(WatchResult.NONE);
    }

    @Test
    void aReportFromTwoGlidesAgoIsStaleOnceTheNextCallsGlideIsUnderWay() {
        RampView ramp = wake(11, 21, 31, 41).build();

        assertThat(at(180.1, ramp, 17.0)).as("glide 2 is two glides ago").isEqualTo(EXTERNAL);
        assertThat(at(180.1, ramp, 25.0)).as("glide 3 may still be reported").isEqualTo(WatchResult.NONE);
    }

    @Test
    void aReportDuringTheFirstGlideMayBeAnywhereFromTheLevelBeforeTheRamp() {
        RampView ramp = wake(11).beforeUnits(units(5.14)).build();

        assertThat(at(1, ramp, 5.14)).isEqualTo(WatchResult.NONE);
        assertThat(at(15, ramp, 8.9)).isEqualTo(WatchResult.NONE);
        assertThat(at(15, ramp, 20.0)).isEqualTo(EXTERNAL);
        assertThat(at(15, ramp, 1.0)).isEqualTo(EXTERNAL);
    }

    @Test
    void beforeAnyCallHasLandedOnlyTheLevelBeforeTheRampAndTheCallsInDoubtAreJudgedAgainst() {
        RampView ramp = RampViews.linear().beforeUnits(units(50)).doubt(units(60)).observed().build();

        assertThat(at(1, ramp, 50.0)).isEqualTo(WatchResult.NONE);
        assertThat(at(1, ramp, 60.0)).isEqualTo(WatchResult.NONE);
        assertThat(at(1, ramp, 70.0)).isEqualTo(EXTERNAL);
    }

    @Test
    void aReportWhileACallIsInDoubtMayBeLaggingOrTheCallsOwnAim() {
        RampView ramp = wake(11, 21, 31).doubt(units(41)).build();

        assertThat(at(120.1, ramp, 17.0)).as("a lagging value").isEqualTo(WatchResult.NONE);
        assertThat(at(120.1, ramp, 41.0)).as("the call in doubt applied").isEqualTo(WatchResult.NONE);
        assertThat(at(120.1, ramp, 47.0)).isEqualTo(EXTERNAL);
    }

    @Test
    void aFallingRampsLaggingReportAboveItsLastTwoAimsIsTheRampsOwn() {
        RampView ramp = wake(90, 80, 70).build();

        assertThat(at(120.1, ramp, 85.0)).as("above both of the last two aims").isEqualTo(WatchResult.NONE);
        assertThat(at(120.1, ramp, 94.0)).isEqualTo(EXTERNAL);
        assertThat(at(120.1, ramp, 66.0)).isEqualTo(EXTERNAL);
    }

    @Test
    void theBandEdgeIsInsideAndOneUnitPastItIsOutsideOnAScaleOfOnePerUnit() {
        Scale whole = new Scale(1, 0, 100, 1, 1, Stepping.GLIDING, 0);
        RampPlan plan = RampPlan.ofValues(Curve.LINEAR, whole, 20, 80, null, null, 60_000);
        RampView ramp = new RampViews.Builder(plan).landed(40, RampViews.NOW_TICK - 10 * SECOND)
            .landed(50, RampViews.NOW_TICK + SECOND).observed().build();

        assertThat(watch(ramp, report(true, 53.0, null))).as("the band is three units").isEqualTo(WatchResult.NONE);
        assertThat(watch(ramp, report(true, 54.0, null))).isEqualTo(EXTERNAL);
        assertThat(watch(ramp, report(true, 37.0, null))).isEqualTo(WatchResult.NONE);
        assertThat(watch(ramp, report(true, 36.0, null))).isEqualTo(EXTERNAL);
    }

    @Test
    void anAimWhoseGlideEndedExactlyOneGlideAgoIsStillInReachAndOneNanosecondMoreIsNot() {
        RampView ramp = wake(11, 21, 31).build();

        now.set(START + 180 * SECOND);
        assertThat(watch(ramp, report(true, 12.0, null))).as("the glide of 21 ended a glide ago: 11 is the one before")
            .isEqualTo(WatchResult.NONE);
        now.set(START + 180 * SECOND + 1);
        assertThat(watch(ramp, report(true, 12.0, null))).as("a nanosecond later it is out, and 21 is the one before")
            .isEqualTo(EXTERNAL);
    }

    @Test
    void aReportMayLagByAWholeGlideSoTheSameValueStaysTheRampsOwnToTheEndOfTheNextGlide() {
        RampView ramp = wake(11, 21, 31).build();

        assertThat(at(125, ramp, 17.0)).isEqualTo(WatchResult.NONE);
        assertThat(at(150, ramp, 17.0)).isEqualTo(WatchResult.NONE);
        assertThat(at(178, ramp, 17.0)).isEqualTo(WatchResult.NONE);
    }

    @Test
    void afterTheFourthCallTheGlideBeforeLastIsOutOfReachAndTheOneBeforeIsStillIn() {
        RampView ramp = wake(11, 21, 31, 41).build();

        assertThat(at(180.5, ramp, 17.0)).as("glide 2 ended 60.5 s ago").isEqualTo(EXTERNAL);
        assertThat(at(200, ramp, 25.0)).as("inside glide 3, 21 to 31").isEqualTo(WatchResult.NONE);
    }

    @Test
    void onShortStepsTheReachStaysThreeSecondsSoAFivePercentChangeIsStillOutside() {
        long tick = RampViews.NOW_TICK;
        RampView ramp = RampViews.linear().landed(units(40), tick - 20 * SECOND).landed(units(41), tick - 2 * SECOND)
            .landed(units(42), tick - SECOND).landed(units(43), tick).landed(units(44), tick + SECOND).observed()
            .build();

        assertThat(watch(ramp, report(true, 49.0, null))).isEqualTo(EXTERNAL);
        assertThat(watch(ramp, report(true, 37.0, null))).as("40 is the one before 41, the oldest in reach")
            .isEqualTo(EXTERNAL);
    }

    @Test
    void theTwoPercentBandIsInsideAtItsEdgeAndOutsideJustPastItOnBothSides() {
        Scale quarters = new Scale(4, 0, 400, 1, 1, Stepping.GLIDING, 2);
        RampPlan plan = RampPlan.ofValues(Curve.LINEAR, quarters, 20, 80, null, null, 60_000);
        RampView ramp = new RampViews.Builder(plan).landed(160, RampViews.NOW_TICK - 10 * SECOND)
            .landed(200, RampViews.NOW_TICK + SECOND).observed().build();

        assertThat(watch(ramp, report(true, 52.0, null))).as("208 units, 200 plus 2 %% of 400").isEqualTo(
            WatchResult.NONE);
        assertThat(watch(ramp, report(true, 52.25, null))).isEqualTo(EXTERNAL);
        assertThat(watch(ramp, report(true, 38.0, null))).as("152 units, 160 minus the band").isEqualTo(
            WatchResult.NONE);
        assertThat(watch(ramp, report(true, 37.75, null))).isEqualTo(EXTERNAL);
    }

    @Test
    void theLeastReachOfThreeSecondsIsInsideAtItsEdgeAndOutsideOneNanosecondPastIt() {
        Scale whole = new Scale(1, 0, 100, 1, 1, Stepping.GLIDING, 0);
        RampPlan plan = RampPlan.ofValues(Curve.LINEAR, whole, 20, 80, null, null, 60_000);
        RampView ramp = new RampViews.Builder(plan).landed(40, RampViews.NOW_TICK - 20 * SECOND)
            .landed(50, RampViews.NOW_TICK - 3 * SECOND).observed().build();

        assertThat(watch(ramp, report(true, 38.0, null))).as("50 ended exactly 3 s ago: 40 is the one before")
            .isEqualTo(WatchResult.NONE);
        now.set(RampViews.NOW_TICK + 1);
        assertThat(watch(ramp, report(true, 38.0, null))).as("a nanosecond later only 50 is in reach")
            .isEqualTo(EXTERNAL);
        assertThat(watch(ramp, report(true, 53.0, null))).as("the high side: 50 plus the band").isEqualTo(
            WatchResult.NONE);
        assertThat(watch(ramp, report(true, 54.0, null))).isEqualTo(EXTERNAL);
    }

    @Test
    void aWatchNeedsATicker() {
        assertThatThrownBy(() -> new HueRampWatch(null)).isInstanceOf(NullPointerException.class)
            .hasMessageContaining("ticker");
    }

    @Test
    void aReportableAimKeepsTheAimBeforeItEvenWhenThatAimIsNoLongerReportable() {
        long tick = RampViews.NOW_TICK;
        RampView ramp = RampViews.linear().beforeUnits(units(80)).landed(units(85), tick + 40 * SECOND, 60 * SECOND)
            .landed(units(60), tick - 18 * SECOND).landed(units(10), tick - 17 * SECOND)
            .landed(units(20), tick + 13 * SECOND, 30 * SECOND).observed().build();

        assertThat(watch(ramp, report(true, 12.0, null))).as("a report from the glide of 20 that began at 10")
            .isEqualTo(WatchResult.NONE);
        assertThat(watch(ramp, report(true, 5.0, null))).as("below every glide").isEqualTo(EXTERNAL);
    }

    @Test
    void aLongGlideAfterShortStepsDoesNotWidenTheWindowToTheLevelBeforeTheRamp() {
        long tick = RampViews.NOW_TICK;
        RampView ramp = RampViews.linear().beforeUnits(units(10)).pruned().landed(units(45), tick - 5 * SECOND)
            .landed(units(46), tick - 3 * SECOND).landed(units(47), tick - 2 * SECOND)
            .landed(units(48), tick - SECOND).landed(units(49), tick).landed(units(57), tick + 8 * SECOND, 8 * SECOND)
            .observed().build();

        assertThat(watch(ramp, report(true, 20.0, null))).as("somebody set 20 %%: not the level before the ramp")
            .isEqualTo(EXTERNAL);
        assertThat(watch(ramp, report(true, 44.0, null))).isEqualTo(WatchResult.NONE);
    }

    @Test
    void aHueAppChangeFivePercentAwayFromAOneSecondStepCurveIsStillAnOutsideChange() {
        long tick = RampViews.NOW_TICK;
        RampView ramp = RampViews.linear().landed(units(40), tick - 6 * SECOND).landed(units(41), tick - 2 * SECOND)
            .landed(units(42), tick - SECOND).landed(units(43), tick).landed(units(44), tick + SECOND).observed()
            .build();

        assertThat(watch(ramp, report(true, 44.0, null))).isEqualTo(WatchResult.NONE);
        assertThat(watch(ramp, report(true, 49.0, null))).as("five percent from the curve").isEqualTo(EXTERNAL);
        assertThat(watch(ramp, report(true, 37.5, null))).isEqualTo(EXTERNAL);
    }

    @Test
    void offIsStillAnOutsideChangeWhileALongGlideIsUnderWay() {
        RampView ramp = wake(11, 21, 31).build();

        now.set(START + 130 * SECOND);
        assertThat(watch(ramp, report(false, 17.0, null))).as("the bridge never reports off mid-glide, so it is one")
            .isEqualTo(EXTERNAL);
    }
}
