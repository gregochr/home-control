package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.platform.core.command.QueueHarness.room;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;

/** What a service needs to end a command for a later one itself: the accepted command, and the outcome. */
class SupersededByTheExecutorTest {

    private static final String LOUNGE = "lounge";
    private static final String KITCHEN = "kitchen";

    private final QueueHarness h = new QueueHarness(LOUNGE, KITCHEN);

    @Test
    void theAcceptedCommandIsToldWithItsSequenceInTheOrderOfAcceptanceAcrossQueues() {
        List<QueuedCommand> told = new ArrayList<>();

        CommandId first = h.queues.enqueueTelling(room(LOUNGE), TestSpecs.on(), "a", told::add);
        CommandId second = h.queues.enqueueTelling(room(KITCHEN), TestSpecs.off(), "b", told::add);

        assertThat(told).extracting(QueuedCommand::id).containsExactly(first, second);
        assertThat(told.get(1).sequence()).isGreaterThan(told.get(0).sequence());
        assertThat(told.get(0).sequence()).isPositive();
    }

    @Test
    void aCommandAnExecutorEndsAsSupersededPointsAtTheLaterOneAndAWaiterFollowsIt() {
        CommandId earlier = h.enqueue(LOUNGE, TestSpecs.on());
        CommandId later = h.enqueue(KITCHEN, TestSpecs.off());
        h.behaviour = (command, context) -> command.id().equals(earlier) ? new Outcome.Superseded(later)
            : new Outcome.Succeeded(false, null);
        CompletableFuture<CommandStatus> waiting = h.queues.outcomes().await(earlier, Duration.ofMinutes(1));

        h.runNext(LOUNGE);

        assertThat(h.outcome(earlier)).isEqualTo(new Outcome.Superseded(later));
        assertThat(waiting).isNotDone();

        h.runNext(KITCHEN);

        assertThat(waiting).isCompletedWithValueMatching(status -> status.outcome()
            .equals(new Outcome.Succeeded(false, null)) && status.commandId().equals(earlier));
        assertThat(h.state(LOUNGE).pendingCommandId()).isNull();
    }
}
