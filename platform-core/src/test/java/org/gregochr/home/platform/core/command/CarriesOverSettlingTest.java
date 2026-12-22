package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.UnaryOperator;

import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.junit.jupiter.api.Test;

/** What a command that only carries the state over leaves of the settling values (STEP-10 3). */
class CarriesOverSettlingTest {

    private final QueueHarness h = new QueueHarness("lounge", "kitchen");

    /** A command like a brightness step: it has a family, depends on it, and only carries its state over. */
    private static FakeCommandSpec step(String... dependsOn) {
        return step(before -> "on, stepped", dependsOn);
    }

    private static FakeCommandSpec step(UnaryOperator<Object> target, String... dependsOn) {
        return FakeCommandSpec.named("step").family(TestSpecs.LIGHTING).dependsOn(dependsOn).desired(target)
            .carriesOver(before -> true).settleTimeout(Duration.ofSeconds(30)).build();
    }

    private void settledOnForTwoSeconds() {
        h.enqueue("lounge", TestSpecs.on());
        h.runNext("lounge");
        h.scheduler.advance(Duration.ofSeconds(2));
    }

    private void run(FakeCommandSpec spec) {
        h.enqueue("lounge", spec);
        h.runNext("lounge");
    }

    private void assertExpiresAfterOneMoreSecond(String value) {
        assertThat(h.scheduler.pendingTasks()).isEqualTo(1);
        h.scheduler.advance(Duration.ofMillis(999));
        assertThat(h.desired("lounge", "lighting")).isEqualTo(value);
        h.scheduler.advance(Duration.ofMillis(1));
        assertThat(h.state("lounge").desired()).as("the first command's time ran out, not a new one").isNull();
    }

    @Test
    void aSpecCarriesNothingOverUnlessItSaysSo() {
        assertThat(new ExplodingSpec(new AtomicBoolean()).carriesOver("on")).isFalse();
        assertThat(new ExplodingSpec(new AtomicBoolean()).carriesOver(null)).isFalse();
    }

    @Test
    void anExistingSettlingValueTakesTheTargetAndKeepsItsTimer() {
        settledOnForTwoSeconds();

        run(step(TestSpecs.LIGHTING));

        assertThat(h.desired("lounge", "lighting")).isEqualTo("on, stepped");
        assertExpiresAfterOneMoreSecond("on, stepped");
    }

    @Test
    void theSameHoldsForACommandThatDoesNotDependOnItsFamily() {
        settledOnForTwoSeconds();

        run(step());

        assertExpiresAfterOneMoreSecond("on, stepped");
    }

    @Test
    void theRewrittenValueSettlesByAReportThatShowsIt() {
        settledOnForTwoSeconds();
        run(step(TestSpecs.LIGHTING));

        h.report("lounge", Map.of("lighting", "on, stepped"));

        assertThat(h.state("lounge").desired()).isNull();
        assertThat(h.scheduler.pendingTasks()).isZero();
    }

    @Test
    void noneIsCreatedWhenThereWasNone() {
        run(step(TestSpecs.LIGHTING));

        assertThat(h.state("lounge").desired()).isNull();
        assertThat(h.scheduler.pendingTasks()).isZero();
    }

    @Test
    void noneIsCreatedWhenTheValueSettledWhileTheCommandRan() {
        settledOnForTwoSeconds();
        h.behaviour = (command, context) -> {
            h.report("lounge", Map.of("lighting", "on"));
            return new Outcome.Succeeded(false, null);
        };

        run(step(TestSpecs.LIGHTING));

        assertThat(h.state("lounge").desired()).isNull();
        assertThat(h.scheduler.pendingTasks()).isZero();
    }

    @Test
    void noneIsCreatedWhenTheValueExpiredWhileTheCommandRan() {
        settledOnForTwoSeconds();
        h.behaviour = (command, context) -> {
            h.scheduler.advance(Duration.ofSeconds(1));
            return new Outcome.Succeeded(false, null);
        };

        run(step(TestSpecs.LIGHTING));

        assertThat(h.state("lounge").desired()).isNull();
        assertThat(h.scheduler.pendingTasks()).isZero();
    }

    @Test
    void aReportThatArrivedWhileTheCommandRanAndShowsTheTargetLeavesNothingBehind() {
        settledOnForTwoSeconds();
        h.projection.settledBy((target, reported) -> target.toString().startsWith(reported.toString()));
        h.behaviour = (command, context) -> {
            h.report("lounge", Map.of("lighting", "on, "));
            return new Outcome.Succeeded(false, null);
        };

        run(step(TestSpecs.LIGHTING));

        assertThat(h.state("lounge").desired()).isNull();
        assertThat(h.scheduler.pendingTasks()).isZero();
    }

    @Test
    void anUnknownTargetDropsTheSettlingValue() {
        settledOnForTwoSeconds();

        run(step(before -> null, TestSpecs.LIGHTING));

        assertThat(h.state("lounge").desired()).isNull();
        assertThat(h.scheduler.pendingTasks()).isZero();
    }

    @Test
    void itStillClearsTheOtherFamiliesItDependsOn() {
        h.enqueue("lounge", TestSpecs.setVolume(10));
        h.runNext("lounge");
        settledOnForTwoSeconds();

        run(step(TestSpecs.LIGHTING, TestSpecs.VOLUME));

        assertThat(h.state("lounge").desired()).containsOnlyKeys("lighting");
    }

    @Test
    void aCommandThatDoesNotCarryOverStillReplacesTheValueAndItsTimer() {
        settledOnForTwoSeconds();

        run(FakeCommandSpec.named("set").family(TestSpecs.LIGHTING).dependsOn(TestSpecs.LIGHTING)
            .desired(before -> "on").build());

        h.scheduler.advance(Duration.ofMillis(2999));
        assertThat(h.desired("lounge", "lighting")).isEqualTo("on");
        h.scheduler.advance(Duration.ofMillis(1));
        assertThat(h.state("lounge").desired()).isNull();
    }

    @Test
    void aCommandWithNoFamilyStillClearsTheSettlingOfWhatItDependsOn() {
        h.enqueue("lounge", TestSpecs.setVolume(10));
        h.runNext("lounge");

        run(FakeCommandSpec.named("nudge").dependsOn(TestSpecs.VOLUME).carriesOver(before -> true).build());

        assertThat(h.state("lounge").desired()).isNull();
        assertThat(h.scheduler.pendingTasks()).isZero();
    }
}
