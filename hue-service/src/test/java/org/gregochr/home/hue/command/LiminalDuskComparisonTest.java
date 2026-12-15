package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;

import org.gregochr.home.platform.core.ramp.Curve;
import org.gregochr.home.platform.core.ramp.Point;
import org.gregochr.home.platform.core.ramp.RampPlan;
import org.gregochr.home.platform.core.ramp.Schedule;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Compares the cubic and linear brightness ramps with liminal's own dusk-fade calculator (docs/STEP-9.md section 5).
 * liminal is a reference, not the specification: the plan's formulas are, and this test shows where and why the
 * service differs, asserting each difference exactly so that a change that moves the curves shows up. The
 * fixture, {@code golden/liminal/dusk-fade.json}, is what {@code DuskLightFadeStepCalculator} returned at the commit
 * named in its header; nothing of liminal's code is here.
 *
 * <p>liminal's start is an integer on the bridge's 1 to 254 scale. The service's {@code from} is that start as a
 * percentage to two decimals, so its start in units differs a little for all but 254, and the offsets of the same
 * levels shift by the bounds below, worked out from the formulas in STEP-9 section 5. The levels themselves, and so
 * the count, are the same in every case. A bound that a run exceeds is a defect, not a reason to widen it.
 */
class LiminalDuskComparisonTest {

    private static final long DURATION_MS = 35L * 60_000;

    /** Largest offset difference in ms: cubic, then linear, by liminal start. */
    private static final Map<Integer, long[]> OFFSET_BOUNDS = Map.of(
        254, new long[] {0, 0},
        152, new long[] {30, 88},
        100, new long[] {2, 4},
        1, new long[] {0, 0});

    /** Largest mirek difference by liminal start. */
    private static final Map<Integer, Integer> MIREK_BOUNDS = Map.of(254, 0, 152, 1, 100, 1, 1, 0);

    private static JsonNode fixture() throws IOException {
        try (InputStream in = LiminalDuskComparisonTest.class.getResourceAsStream("/golden/liminal/dusk-fade.json")) {
            return JsonMapper.builder().build().readTree(in);
        }
    }

    private static RampPlan plan(Curve curve, int start) {
        return RampPlan.ofValues(curve, HueScales.BRIGHTNESS, HueScales.BRIGHTNESS.toValue(start), 0.0, 222, 500,
            DURATION_MS);
    }

    @Test
    void theFixtureNamesTheLiminalCommitItCameFrom() throws IOException {
        JsonNode source = fixture().path("source");

        assertThat(source.path("liminalCommit").asString()).matches("[0-9a-f]{40}");
        assertThat(source.path("generator").asString()).isEqualTo("LiminalDuskGenerator.java.txt");
        assertThat(fixture().path("cases")).hasSize(8);
    }

    @Test
    void everyCubicAndLinearDuskFadeHasLiminalsLevelsAndOffsetsWithinTheStatedBounds() throws IOException {
        int compared = 0;
        for (JsonNode golden : fixture().path("cases")) {
            int start = golden.path("startBrightness").asInt();
            boolean cubic = golden.path("curve").asString().equals("ADVANCED");
            assertThat(golden.path("durationMs").asLong()).isEqualTo(DURATION_MS);
            List<Point> points = plan(cubic ? Curve.CUBIC : Curve.LINEAR, start).schedule().points();
            JsonNode steps = golden.path("steps");
            long offsetBound = OFFSET_BOUNDS.get(start)[cubic ? 0 : 1];
            String name = golden.path("curve").asString() + " from " + start;

            assertThat(points).as(name + ": one point for each of liminal's steps").hasSize(steps.size());
            for (int i = 0; i < steps.size(); i++) {
                assertThat(points.get(i).units()).as(name + " level " + i)
                    .isEqualTo(steps.get(i).path("brightness").asDouble());
                assertThat(Math.abs(points.get(i).offsetMs() - steps.get(i).path("offsetMs").asLong()))
                    .as(name + " offset " + i).isLessThanOrEqualTo(offsetBound);
                assertThat(Math.abs(points.get(i).mirek() - steps.get(i).path("mirek").asInt()))
                    .as(name + " mirek " + i).isLessThanOrEqualTo(MIREK_BOUNDS.get(start));
                compared++;
            }
            assertThat(points.getLast().offsetMs()).isEqualTo(DURATION_MS);
            assertThat(steps.get(steps.size() - 1).path("offsetMs").asLong()).isEqualTo(DURATION_MS);
        }
        assertThat(compared).isEqualTo(2 * (254 + 152 + 100 + 1));
    }

    @Test
    void theBoundsAreTightSoALooserRunWouldBeNoticed() throws IOException {
        for (JsonNode golden : fixture().path("cases")) {
            int start = golden.path("startBrightness").asInt();
            boolean cubic = golden.path("curve").asString().equals("ADVANCED");
            List<Point> points = plan(cubic ? Curve.CUBIC : Curve.LINEAR, start).schedule().points();
            long worst = 0;
            for (int i = 0; i < points.size(); i++) {
                worst = Math.max(worst, Math.abs(points.get(i).offsetMs()
                    - golden.path("steps").get(i).path("offsetMs").asLong()));
            }
            assertThat(worst).as(golden.path("curve").asString() + " from " + start)
                .isEqualTo(OFFSET_BOUNDS.get(start)[cubic ? 0 : 1]);
        }
    }

    @Test
    void aFullBrightnessStartHasLiminalsOffsetsMirekAndTransitionsExactly() throws IOException {
        for (JsonNode golden : fixture().path("cases")) {
            if (golden.path("startBrightness").asInt() != 254) {
                continue;
            }
            boolean cubic = golden.path("curve").asString().equals("ADVANCED");
            Schedule schedule = plan(cubic ? Curve.CUBIC : Curve.LINEAR, 254).schedule();
            JsonNode steps = golden.path("steps");

            for (int i = 0; i < steps.size() - 1; i++) {
                assertThat(schedule.points().get(i).offsetMs()).isEqualTo(steps.get(i).path("offsetMs").asLong());
                assertThat(schedule.points().get(i).mirek()).isEqualTo(steps.get(i).path("mirek").asInt());
                assertThat(schedule.transitionAfterMs(i)).as("transition " + i)
                    .isEqualTo(steps.get(i).path("transitionMs").asLong());
            }
            JsonNode off = steps.get(steps.size() - 1);
            assertThat(schedule.points().getLast()).isEqualTo(new Point(off.path("offsetMs").asLong(), 0.0,
                off.path("mirek").asInt()));
        }
    }

    @Test
    void aOneUnitStartHasNoLevelsAndOnlyTheOffStepAtTheEnd() throws IOException {
        for (JsonNode golden : fixture().path("cases")) {
            if (golden.path("startBrightness").asInt() == 1) {
                assertThat(golden.path("steps")).hasSize(1);
                assertThat(golden.path("steps").get(0).path("brightness").asInt()).isZero();
            }
        }
        assertThat(plan(Curve.CUBIC, 1).schedule().points()).hasSize(1);
        assertThat(plan(Curve.LINEAR, 1).schedule().points()).hasSize(1);
    }
}
