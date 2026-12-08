package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.util.UUID;

import org.gregochr.home.platform.core.ResourceId;
import org.junit.jupiter.api.Test;

/**
 * What a command of a family has applied to a resource, so an older command that reaches the device late can tell a
 * newer one got there first and end as dropped-stale without writing.
 */
class AppliedTest {

    private static final CommandFamily LIGHTING = CommandFamily.of(TestSpecs.LIGHTING);
    private static final CommandFamily GROUPING = CommandFamily.of(TestSpecs.GROUPING);

    private final QueueHarness h = new QueueHarness("lounge", "kitchen", "home");
    private final ResourceId lounge = QueueHarness.room("lounge");
    private final ResourceId kitchen = QueueHarness.room("kitchen");

    @Test
    void aCommandIsNotNewerAppliedBeforeAnythingWasRecorded() {
        CommandId older = h.enqueue("lounge", TestSpecs.toggle());

        assertThat(h.queues.newerApplied(lounge, LIGHTING, older)).isFalse();
    }

    @Test
    void anOlderCommandSeesThatANewerOneApplied() {
        CommandId older = h.enqueue("lounge", TestSpecs.toggle());
        CommandId newer = h.enqueue("home", TestSpecs.off());

        h.queues.recordApplied(lounge, LIGHTING, newer);

        assertThat(h.queues.newerApplied(lounge, LIGHTING, older)).isTrue();
    }

    @Test
    void theCommandThatAppliedAndANewerOneDoNotSeeItAsNewer() {
        CommandId older = h.enqueue("lounge", TestSpecs.toggle());
        CommandId applied = h.enqueue("home", TestSpecs.off());
        CommandId newest = h.enqueue("kitchen", TestSpecs.toggle());
        h.queues.recordApplied(lounge, LIGHTING, applied);

        assertThat(h.queues.newerApplied(lounge, LIGHTING, applied)).isFalse();
        assertThat(h.queues.newerApplied(lounge, LIGHTING, newest)).isFalse();
        assertThat(h.queues.newerApplied(lounge, LIGHTING, older)).isTrue();
    }

    @Test
    void anOlderRecordNeverLowersTheNewestOne() {
        CommandId oldest = h.enqueue("lounge", TestSpecs.toggle());
        CommandId middle = h.enqueue("kitchen", TestSpecs.toggle());
        CommandId newest = h.enqueue("home", TestSpecs.off());

        h.queues.recordApplied(lounge, LIGHTING, newest);
        h.queues.recordApplied(lounge, LIGHTING, oldest);

        assertThat(h.queues.newerApplied(lounge, LIGHTING, middle)).isTrue();
    }

    @Test
    void whatWasAppliedToOneResourceOrFamilyDoesNotReachAnother() {
        CommandId older = h.enqueue("lounge", TestSpecs.toggle());
        CommandId newer = h.enqueue("home", TestSpecs.off());

        h.queues.recordApplied(lounge, LIGHTING, newer);

        assertThat(h.queues.newerApplied(kitchen, LIGHTING, older)).isFalse();
        assertThat(h.queues.newerApplied(lounge, GROUPING, older)).isFalse();
    }

    @Test
    void aFinishedCommandCanStillBeRecordedAndAsked() {
        CommandId older = h.enqueue("lounge", TestSpecs.toggle());
        CommandId newer = h.enqueue("home", TestSpecs.off());
        h.runNext("home");

        h.queues.recordApplied(lounge, LIGHTING, newer);

        assertThat(h.queues.newerApplied(lounge, LIGHTING, older)).isTrue();
    }

    @Test
    void anExecutorMayEndACommandAsDroppedStaleAndItsWaitersSeeIt() {
        CommandId older = h.enqueue("lounge", TestSpecs.toggle());
        CommandId newer = h.enqueue("home", TestSpecs.off());
        h.runNext("home");
        h.queues.recordApplied(lounge, LIGHTING, newer);
        h.behaviour = (command, context) -> h.queues.newerApplied(lounge, LIGHTING, command.id())
            ? new Outcome.DroppedStale() : new Outcome.Succeeded(false, null);

        h.runNext("lounge");

        assertThat(h.outcome(older)).isEqualTo(new Outcome.DroppedStale());
        assertThat(h.state("lounge").desired()).isNull();
    }

    @Test
    void anUnknownCommandRecordsNothingAndIsNeverStale() {
        CommandId newer = h.enqueue("home", TestSpecs.off());
        CommandId unknown = new CommandId(new UUID(9, 9));
        h.queues.recordApplied(lounge, LIGHTING, newer);

        h.queues.recordApplied(kitchen, LIGHTING, unknown);

        assertThat(h.queues.newerApplied(kitchen, LIGHTING, newer)).isFalse();
        assertThat(h.queues.newerApplied(lounge, LIGHTING, unknown)).isFalse();
    }

    @Test
    void validatesItsParts() {
        CommandId command = h.enqueue("lounge", TestSpecs.toggle());
        ResourceId nowhere = QueueHarness.room("nowhere");

        assertThatIllegalArgumentException().isThrownBy(() -> h.queues.recordApplied(nowhere, LIGHTING, command))
            .withMessageContaining("hue:rooms/nowhere");
        assertThatIllegalArgumentException().isThrownBy(() -> h.queues.newerApplied(nowhere, LIGHTING, command))
            .withMessageContaining("hue:rooms/nowhere");
        assertThatNullPointerException().isThrownBy(() -> h.queues.recordApplied(lounge, null, command))
            .withMessage("family");
        assertThatNullPointerException().isThrownBy(() -> h.queues.recordApplied(lounge, LIGHTING, null))
            .withMessage("by");
        assertThatNullPointerException().isThrownBy(() -> h.queues.newerApplied(lounge, null, command))
            .withMessage("family");
        assertThatNullPointerException().isThrownBy(() -> h.queues.newerApplied(lounge, LIGHTING, null))
            .withMessage("command");
    }
}
