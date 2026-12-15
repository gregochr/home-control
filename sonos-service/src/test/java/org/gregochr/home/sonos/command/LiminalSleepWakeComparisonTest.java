package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.platform.core.ramp.Curve;
import org.gregochr.home.platform.core.ramp.Point;
import org.gregochr.home.platform.core.ramp.RampPlan;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Compares the volume ramps with liminal's own calculators (docs/STEP-9.md section 5). liminal is a reference, not
 * the specification: the plan's formulas are, and this test shows where and why the service differs, asserting each
 * difference exactly so that a change that moves the curves shows up. The fixtures,
 * {@code golden/liminal/sleep-ramp.json} and {@code wake-ramp.json}, are what {@code SleepService.buildRampSchedule}
 * and {@code AlarmJob}'s wake formula returned at the commit named in their headers; nothing of liminal's code is
 * here.
 *
 * <p>Stated tolerances: liminal rounds each gap and sums them, while the service rounds each offset, so the n-th
 * offset of a logarithmic ramp may differ by up to {@code ceil(n / 2)} ms, and no more. Everything else is exact, but
 * for two expected, documented differences: the logarithmic tail (below), and the odd linear start, whose cause the
 * last test pins. In both the service is the one that lands on the deadline.
 */
class LiminalSleepWakeComparisonTest {

    private static final long MINUTE = 60_000L;
    private static final long DURATION_MS = 25 * MINUTE;

    private static JsonNode fixture(String name) throws IOException {
        try (InputStream in = LiminalSleepWakeComparisonTest.class.getResourceAsStream("/golden/liminal/" + name)) {
            return JsonMapper.builder().build().readTree(in);
        }
    }

    private static JsonNode sleepCase(Curve curve, int start) throws IOException {
        String name = curve == Curve.LOGARITHMIC ? "LOGARITHMIC" : "LINEAR";
        for (JsonNode golden : fixture("sleep-ramp.json").path("cases")) {
            if (golden.path("curve").asString().equals(name) && golden.path("startVolume").asInt() == start) {
                return golden;
            }
        }
        throw new AssertionError("no golden case " + name + " " + start);
    }

    private static List<Point> sleep(Curve curve, int start) {
        return RampPlan.ofValues(curve, SonosScales.VOLUME, start, 0.0, null, null, DURATION_MS)
            .schedule().points();
    }

    private static void assertWithinHalfAMillisecondPerStep(List<Point> points, JsonNode steps, int count,
                                                            String name) {
        for (int i = 0; i < count; i++) {
            long allowed = (i + 2) / 2;
            assertThat(Math.abs(points.get(i).offsetMs() - steps.get(i).path("offsetMs").asLong()))
                .as(name + " offset of step " + (i + 1)).isLessThanOrEqualTo(allowed);
        }
    }

    @Test
    void theFixturesNameTheLiminalCommitTheyCameFrom() throws IOException {
        for (String name : List.of("sleep-ramp.json", "wake-ramp.json")) {
            assertThat(fixture(name).path("source").path("liminalCommit").asString()).matches("[0-9a-f]{40}");
        }
        assertThat(fixture("sleep-ramp.json").path("source").path("generator").asString())
            .isEqualTo("LiminalSleepWakeGenerator.java.txt");
        assertThat(fixture("sleep-ramp.json").path("cases")).hasSize(5);
        assertThat(fixture("wake-ramp.json").path("cases")).hasSize(2);
    }

    @Test
    void logarithmicFromFortyHasLiminalsLevelsAndOffsetsWithinHalfAMillisecondPerStep() throws IOException {
        JsonNode steps = sleepCase(Curve.LOGARITHMIC, 40).path("steps");
        List<Point> points = sleep(Curve.LOGARITHMIC, 40);

        assertThat(points).hasSize(steps.size());
        for (int i = 0; i < steps.size(); i++) {
            assertThat(points.get(i).units()).isEqualTo(steps.get(i).path("volume").asDouble());
        }
        assertWithinHalfAMillisecondPerStep(points, steps, points.size(), "logarithmic from 40");
        assertThat(points.getLast().offsetMs()).isEqualTo(DURATION_MS);
    }

    @Test
    void logarithmicFromSixtyAndAHundredDropTheLevelsPastTheDeadlineAndJumpToZeroAtIt() throws IOException {
        for (int start : new int[] {60, 100}) {
            JsonNode steps = sleepCase(Curve.LOGARITHMIC, start).path("steps");
            List<Point> points = sleep(Curve.LOGARITHMIC, start);
            // the levels the exponential never reaches: v <= start * e^-4, which liminal clamps to the deadline
            List<Integer> pastTheEnd = new ArrayList<>();
            for (int level = 1; level < start; level++) {
                if (level <= start * Math.exp(-4.0)) {
                    pastTheEnd.add(level);
                }
            }
            assertThat(pastTheEnd).as("start " + start).containsExactly(1);

            // liminal: ..., level 2, level 1 (clamped to the deadline), then 0 a floor later
            int n = steps.size();
            assertThat(steps.get(n - 3).path("volume").asInt()).isEqualTo(2);
            assertThat(steps.get(n - 2).path("volume").asInt()).isEqualTo(1);
            assertThat(steps.get(n - 1).path("volume").asInt()).isZero();
            assertThat(steps.get(n - 1).path("offsetMs").asLong() - steps.get(n - 2).path("offsetMs").asLong())
                .isEqualTo(500);
            assertThat(Math.abs(steps.get(n - 2).path("offsetMs").asLong() - DURATION_MS))
                .isLessThanOrEqualTo(n / 2);

            // the service: the same levels down to 2 within the stated tolerance, then 0 at the duration, nothing after
            assertThat(points).as("start " + start).hasSize(n - 1);
            for (int i = 0; i < n - 2; i++) {
                assertThat(points.get(i).units()).isEqualTo(steps.get(i).path("volume").asDouble());
            }
            assertWithinHalfAMillisecondPerStep(points, steps, n - 2, "logarithmic from " + start);
            assertThat(points.getLast()).isEqualTo(new Point(DURATION_MS, 0.0, null));
            assertThat(points).noneMatch(point -> point.offsetMs() > DURATION_MS);
        }
    }

    @Test
    void linearFromFortyHasLiminalsLevelsAndOffsetsExactly() throws IOException {
        JsonNode steps = sleepCase(Curve.LINEAR, 40).path("steps");
        List<Point> points = sleep(Curve.LINEAR, 40);

        assertThat(points).hasSize(steps.size());
        for (int i = 0; i < steps.size(); i++) {
            assertThat(points.get(i).units()).isEqualTo(steps.get(i).path("volume").asDouble());
            assertThat(points.get(i).offsetMs()).isEqualTo(steps.get(i).path("offsetMs").asLong());
        }
    }

    /**
     * Expected, documented difference (found by the 9a comparison). The plan states "everything else is exact", but
     * liminal's linear ramp from 41 divides 25 min into 21 gaps with integer division (71,428 ms, losing 12 ms in
     * all), where the service rounds each offset and lands exactly on the duration, as the formula tests require. The
     * levels are the same. This test pins the difference to its cause, so it cannot grow unseen: at step n the
     * service's offset minus liminal's is exactly {@code round(n * T / 21) - n * floor(T / 21)}, which is 12 ms at the
     * last step.
     */
    @Test
    void linearFromFortyOneHasLiminalsLevelsAndDiffersInOffsetOnlyByLiminalsFlooredGap() throws IOException {
        JsonNode steps = sleepCase(Curve.LINEAR, 41).path("steps");
        List<Point> points = sleep(Curve.LINEAR, 41);
        long levels = steps.size();
        long flooredGap = DURATION_MS / levels;

        assertThat(points).hasSize(steps.size());
        assertThat(steps.get(0).path("delayMs").asLong()).isEqualTo(flooredGap);
        for (int i = 0; i < steps.size(); i++) {
            long n = i + 1L;
            assertThat(points.get(i).units()).isEqualTo(steps.get(i).path("volume").asDouble());
            assertThat(steps.get(i).path("offsetMs").asLong()).isEqualTo(n * flooredGap);
            assertThat(points.get(i).offsetMs() - steps.get(i).path("offsetMs").asLong())
                .isEqualTo(Math.round((double) n * DURATION_MS / levels) - n * flooredGap);
        }
        assertThat(points.getLast().offsetMs()).isEqualTo(DURATION_MS);
        assertThat(DURATION_MS - steps.get(steps.size() - 1).path("offsetMs").asLong()).isEqualTo(12);
    }

    @Test
    void wakeFromTenToSixtyOverThirtyMinutesIsExactlyLiminals() throws IOException {
        assertWake(fixture("wake-ramp.json").path("cases").get(0), 10, 60, 30);
    }

    @Test
    void wakeFromZeroToFiveOverTwoMinutesIsExactlyLiminals() throws IOException {
        assertWake(fixture("wake-ramp.json").path("cases").get(1), 0, 5, 2);
    }

    private static void assertWake(JsonNode golden, int from, int to, int minutes) {
        assertThat(golden.path("startVolume").asInt()).isEqualTo(from);
        assertThat(golden.path("targetVolume").asInt()).isEqualTo(to);
        assertThat(golden.path("rampMinutes").asInt()).isEqualTo(minutes);
        JsonNode steps = golden.path("steps");
        List<Point> points = RampPlan.ofValues(Curve.WAKE, SonosScales.VOLUME, from, to, null, null,
            minutes * MINUTE).schedule().points();

        assertThat(points).hasSize(steps.size());
        for (int i = 0; i < steps.size(); i++) {
            assertThat(points.get(i).units()).isEqualTo(steps.get(i).path("volume").asDouble());
            assertThat(points.get(i).offsetMs()).isEqualTo(steps.get(i).path("offsetMs").asLong());
        }
        assertThat(points.getLast()).isEqualTo(new Point(minutes * MINUTE, to, null));
    }
}
