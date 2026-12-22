package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.junit.jupiter.api.Test;

/** What a command that did nothing leaves of the settling values (STEP-10 3). */
class NoopSettlingTest {

    private final QueueHarness h = new QueueHarness("lounge", "kitchen");

    /** A command like a brightness step: it has a family, depends on it, and may find it has nothing to do. */
    private static FakeCommandSpec step(String... dependsOn) {
        return FakeCommandSpec.named("step").family(TestSpecs.LIGHTING).dependsOn(dependsOn)
            .desired(before -> before).build();
    }

    private void settledOnForTwoSeconds() {
        h.enqueue("lounge", TestSpecs.on());
        h.runNext("lounge");
        h.scheduler.advance(Duration.ofSeconds(2));
    }

    @Test
    void aNoopOfACommandThatDependsOnItsOwnFamilyKeepsTheSettlingValueAndItsTimer() {
        settledOnForTwoSeconds();
        h.behaviour = (command, context) -> new Outcome.Succeeded(true, null);

        h.enqueue("lounge", step(TestSpecs.LIGHTING));
        h.runNext("lounge");

        assertThat(h.desired("lounge", "lighting")).isEqualTo("on");
        assertThat(h.scheduler.pendingTasks()).isEqualTo(1);
        h.scheduler.advance(Duration.ofMillis(999));
        assertThat(h.desired("lounge", "lighting")).isEqualTo("on");
        h.scheduler.advance(Duration.ofMillis(1));
        assertThat(h.state("lounge").desired()).as("the first command's time ran out, not a new one").isNull();
    }

    @Test
    void aNoopOfACommandWithAFamilyItDoesNotDependOnKeepsItsSettlingTimerToo() {
        settledOnForTwoSeconds();
        h.behaviour = (command, context) -> new Outcome.Succeeded(true, null);

        h.enqueue("lounge", step());
        h.runNext("lounge");

        h.scheduler.advance(Duration.ofSeconds(1));
        assertThat(h.state("lounge").desired()).isNull();
        assertThat(h.scheduler.pendingTasks()).isZero();
    }

    @Test
    void aNoopStillClearsTheOtherFamiliesItDependsOn() {
        h.enqueue("lounge", TestSpecs.setVolume(10));
        h.runNext("lounge");
        settledOnForTwoSeconds();
        h.behaviour = (command, context) -> new Outcome.Succeeded(true, null);

        h.enqueue("lounge", step(TestSpecs.LIGHTING, TestSpecs.VOLUME));
        h.runNext("lounge");

        assertThat(h.state("lounge").desired()).containsOnlyKeys("lighting");
    }

    @Test
    void theSameCommandThatDidSomethingReplacesTheSettlingValueAndItsTimer() {
        settledOnForTwoSeconds();

        h.enqueue("lounge", step(TestSpecs.LIGHTING));
        h.runNext("lounge");

        h.scheduler.advance(Duration.ofMillis(2999));
        assertThat(h.desired("lounge", "lighting")).isEqualTo("on");
        h.scheduler.advance(Duration.ofMillis(1));
        assertThat(h.state("lounge").desired()).isNull();
    }

    @Test
    void aNoopThatNamesWhatItAppliedStillReplacesTheSettlingValue() {
        settledOnForTwoSeconds();
        h.behaviour = (command, context) -> new Outcome.Succeeded(true, "off");

        h.enqueue("lounge", step(TestSpecs.LIGHTING));
        h.runNext("lounge");

        assertThat(h.desired("lounge", "lighting")).isEqualTo("off");
    }

    @Test
    void aNoopWithNoFamilyStillClearsTheSettlingOfWhatItDependsOn() {
        h.enqueue("lounge", TestSpecs.setVolume(10));
        h.runNext("lounge");
        h.behaviour = (command, context) -> new Outcome.Succeeded(true, null);

        h.enqueue("lounge", TestSpecs.volumeUp(1));
        h.runNext("lounge");

        assertThat(h.state("lounge").desired()).isNull();
        assertThat(h.scheduler.pendingTasks()).isZero();
    }
}
