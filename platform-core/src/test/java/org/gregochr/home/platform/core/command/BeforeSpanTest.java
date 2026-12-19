package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * The span of levels the rooms of a ramp had before it (STEP-9 2.4, 2.6): it widens the watch's band at both ends
 * wherever the single level before the ramp did, and a span of one level is that level exactly as before.
 */
class BeforeSpanTest {

    private static final long SECOND = 1_000_000_000L;

    private static final AimHistory.Landed ONLY = new AimHistory.Landed(50, 100 * SECOND, SECOND);

    @Test
    void withNoAimLandedTheReachIsTheWholeBeforeSpan() {
        AimHistory none = new AimHistory(List.of(), List.of(), false);

        assertThat(none.reach(10, 60, 0)).isEqualTo(new AimHistory.Span(10, 60));
    }

    @Test
    void whileTheFirstAimIsReportableAndNothingWasDroppedBothEndsOfTheSpanWiden() {
        AimHistory kept = new AimHistory(List.of(ONLY), List.of(), false);

        assertThat(kept.reach(10, 80, 100 * SECOND)).isEqualTo(new AimHistory.Span(10, 80));
        assertThat(kept.reach(60, 80, 100 * SECOND)).as("the low end is what widens when above the aim")
            .isEqualTo(new AimHistory.Span(50, 80));
        assertThat(kept.reach(10, 30, 100 * SECOND)).as("the high end is what widens when below the aim")
            .isEqualTo(new AimHistory.Span(10, 50));
    }

    @Test
    void anAimThatWasDroppedTakesTheWholeSpanOutOfReach() {
        AimHistory dropped = new AimHistory(List.of(ONLY), List.of(), true);

        assertThat(dropped.reach(10, 80, 100 * SECOND)).isEqualTo(new AimHistory.Span(50, 50));
    }

    @Test
    void onceTheFirstAimIsNoLongerReportableTheSpanIsOutOfReach() {
        AimHistory kept = new AimHistory(List.of(ONLY), List.of(), false);

        assertThat(kept.reach(10, 80, 200 * SECOND)).isEqualTo(new AimHistory.Span(50, 50));
    }

    @Test
    void aSpanOfOneLevelIsTheSingleLevelInEveryCase() {
        AimHistory none = new AimHistory(List.of(), List.of(), false);
        AimHistory kept = new AimHistory(List.of(ONLY), List.of(), false);
        AimHistory dropped = new AimHistory(List.of(ONLY), List.of(), true);

        assertThat(none.reach(80, 80, 0)).isEqualTo(none.reach(80, 0));
        assertThat(kept.reach(80, 80, 100 * SECOND)).isEqualTo(kept.reach(80, 100 * SECOND));
        assertThat(dropped.reach(80, 80, 100 * SECOND)).isEqualTo(dropped.reach(80, 100 * SECOND));
        assertThat(kept.reach(80, 200 * SECOND)).isEqualTo(new AimHistory.Span(50, 50));
    }

    @Test
    void aimsInDoubtWidenTheSpanWithoutDroppingIt() {
        AimHistory doubted = new AimHistory(List.of(), List.of(30.0), false);

        assertThat(doubted.reach(10, 60, 0)).isEqualTo(new AimHistory.Span(10, 60));
        assertThat(new AimHistory(List.of(), List.of(70.0), false).reach(10, 60, 0))
            .isEqualTo(new AimHistory.Span(10, 70));
    }

    @Test
    void withAimsInDoubtTheWatchedBandReachesBothEndsOfTheSpan() {
        WatchedAims aims = new WatchedAims(10, 60);
        aims.aimed(30);

        assertThat(aims.watched()).containsExactly(10.0, 60.0);
    }

    @Test
    void anAimInDoubtOutsideTheSpanWidensTheWatchedBandAndOneLandedDropsTheSpan() {
        WatchedAims aims = new WatchedAims(10, 60);
        aims.aimed(70);

        assertThat(aims.watched()).containsExactly(10.0, 70.0);

        aims.landed(70, 5 * SECOND, SECOND, 5 * SECOND);
        aims.callOver();

        assertThat(aims.watched()).as("no doubt left: the last two aims").containsExactly(null, 70.0);
    }

    @Test
    void anAimInDoubtAfterOneAimHasLandedDoesNotBringTheSpanBack() {
        WatchedAims aims = new WatchedAims(10, 60);
        aims.landed(30, 5 * SECOND, 0, 5 * SECOND);
        aims.callOver();
        aims.aimed(28);

        assertThat(aims.watched()).as("the watch bounds the span in time, so the doubt does not carry it")
            .containsExactly(28.0, 30.0);
    }

    @Test
    void aSpanOfOneLevelWatchesAsTheSingleLevelDid() {
        WatchedAims one = new WatchedAims(40);
        one.aimed(36);
        WatchedAims same = new WatchedAims(40, 40);
        same.aimed(36);

        assertThat(one.watched()).containsExactly(36.0, 40.0);
        assertThat(same.watched()).containsExactly(36.0, 40.0);
    }

    @Test
    void theStartNormalisesALowAndAHighThatWereGivenTheWrongWayRound() {
        RampStart start = new RampStart("k", "f", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000),
            java.time.Instant.EPOCH, 0, 60, false, false, java.util.Set.of(), List.of(), java.util.Map.of(), null,
            10);

        assertThat(start.beforeUnits()).isEqualTo(10.0);
        assertThat(start.beforeHigh()).isEqualTo(60.0);
        assertThat(new RampStart("k", "f", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000), java.time.Instant.EPOCH, 0,
            45, false, false, java.util.Set.of(), List.of()).beforeHigh()).as("one level is both ends").isEqualTo(45.0);
    }

    @Test
    void theTwoAimBandReachesBothEndsOfTheSpanBeforeAnyAimHasLanded() {
        RampView.Watching none = watching(null, null, history(false), 10, 60);

        assertThat(WatchBand.low(none, 0)).isEqualTo(10.0);
        assertThat(WatchBand.high(none, 0)).isEqualTo(60.0);
        assertThat(WatchBand.low(none, 1_000 * SECOND)).as("no aim has landed, so nothing has started to lapse")
            .isEqualTo(10.0);
    }

    @Test
    void whileTheOnlyAimIsReportableTheBandReachesBothEndsOfTheSpan() {
        RampView.Watching one = watching(null, 30.0, history(false, aim(30, 100)), 10, 60);

        assertThat(WatchBand.low(one, 101 * SECOND)).isEqualTo(10.0);
        assertThat(WatchBand.high(one, 101 * SECOND)).isEqualTo(60.0);
        assertThat(WatchBand.low(one, 103 * SECOND)).as("exactly the reach (3 s) after it landed").isEqualTo(10.0);
    }

    @Test
    void onceTheOnlyAimIsNoLongerReportableTheSpanIsOutOfTheBand() {
        RampView.Watching one = watching(null, 30.0, history(false, aim(30, 100)), 10, 60);

        assertThat(WatchBand.low(one, 104 * SECOND)).isEqualTo(30.0);
        assertThat(WatchBand.high(one, 104 * SECOND)).isEqualTo(30.0);
    }

    @Test
    void aSlowTransitionKeepsTheSpanForItsOwnLongerReach() {
        AimHistory.Landed slow = new AimHistory.Landed(30, 100 * SECOND, 60 * SECOND);
        RampView.Watching one = watching(null, 30.0, new AimHistory(List.of(slow), List.of(), false), 10, 60);

        assertThat(WatchBand.low(one, 150 * SECOND)).isEqualTo(10.0);
        assertThat(WatchBand.low(one, 161 * SECOND)).isEqualTo(30.0);
    }

    @Test
    void onceTwoAimsHaveLandedTheSpanIsOutOfTheBandHoweverRecently() {
        RampView.Watching two = watching(30.0, 28.0, history(false, aim(30, 100), aim(28, 100)), 10, 60);

        assertThat(WatchBand.low(two, 100 * SECOND)).isEqualTo(28.0);
        assertThat(WatchBand.high(two, 100 * SECOND)).isEqualTo(30.0);
    }

    @Test
    void anAimThatWasDroppedTakesTheSpanOutOfTheBand() {
        RampView.Watching pruned = watching(30.0, 28.0, history(true, aim(28, 100)), 10, 60);

        assertThat(WatchBand.low(pruned, 100 * SECOND)).isEqualTo(28.0);
        assertThat(WatchBand.high(pruned, 100 * SECOND)).isEqualTo(30.0);
    }

    @Test
    void theTwoAimBandOfOneLevelIsTheLastTwoAimsAndThatLevelAsBefore() {
        assertThat(WatchBand.low(watching(null, null, history(false), 40, 40), 0)).isEqualTo(40.0);
        assertThat(WatchBand.high(watching(null, null, history(false), 40, 40), 0)).isEqualTo(40.0);
        RampView.Watching one = watching(null, 36.0, history(false, aim(36, 100)), 40, 40);
        assertThat(WatchBand.low(one, 101 * SECOND)).isEqualTo(36.0);
        assertThat(WatchBand.high(one, 101 * SECOND)).as("the level before, while reportable").isEqualTo(40.0);
        assertThat(WatchBand.high(one, 110 * SECOND)).isEqualTo(36.0);
    }

    @Test
    void aWatchingStateWithoutASpanHasTheOneLevelAtBothEnds() {
        RampView.Watching one = new RampView.Watching(RampView.Phase.RUNNING, true, false, false, 40, null, null,
            new AimHistory(List.of(), List.of(), false));

        assertThat(one.beforeHigh()).isEqualTo(40.0);
        assertThat(one.beforeUnits()).isEqualTo(40.0);
    }

    private static AimHistory.Landed aim(double units, long landedAtSeconds) {
        return new AimHistory.Landed(units, landedAtSeconds * SECOND, 0);
    }

    private static AimHistory history(boolean pruned, AimHistory.Landed... landed) {
        return new AimHistory(List.of(landed), List.of(), pruned);
    }

    private static RampView.Watching watching(Double prev, Double last, AimHistory history, double low,
                                              double high) {
        return new RampView.Watching(RampView.Phase.RUNNING, true, false, false, low, prev, last, history, high);
    }
}
