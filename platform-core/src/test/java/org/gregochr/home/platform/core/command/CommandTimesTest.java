package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.gregochr.home.platform.core.testing.TestPatience.PATIENCE;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.state.CommandEventData;
import org.gregochr.home.platform.core.state.CommandEventStatus;
import org.gregochr.home.platform.core.state.EventType;
import org.gregochr.home.platform.core.testing.RecordingSubscriber;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The caller and the times a command carries, from the manual clock, in statuses and in {@code command} events. */
class CommandTimesTest {

    private static final String CLIENT = "test-client";

    private final QueueHarness h = new QueueHarness("lounge");
    private final RecordingSubscriber sink = new RecordingSubscriber();
    private final Instant t0 = h.clock.instant();

    private static Outcome.Executed ok() {
        return new Outcome.Succeeded(false, null);
    }

    @BeforeEach
    void listen() {
        h.store.subscribe(null, sink);
    }

    private void expectEvents(CommandEventData... expected) {
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.events().stream()
            .filter(event -> event.type() == EventType.COMMAND).map(event -> (CommandEventData) event.data()))
            .containsExactly(expected));
    }

    @Test
    void aSucceededCommandCarriesItsClientAndAllThreeTimes() {
        CommandId id = h.enqueue("lounge", TestSpecs.on());
        h.clock.advance(Duration.ofSeconds(2));
        h.behaviour = (command, context) -> {
            h.clock.advance(Duration.ofSeconds(3));
            return ok();
        };

        h.runNext("lounge");

        CommandStatus status = h.queues.status(id).orElseThrow();
        assertThat(status).isEqualTo(new CommandStatus(id, "on", CommandStatus.Phase.FINAL, ok(), CLIENT, t0,
            t0.plusSeconds(2), t0.plusSeconds(5)));
        expectEvents(new CommandEventData(id.toString(), "on", CommandEventStatus.SUCCEEDED, null, null, null)
                .withCaller(CLIENT, t0, t0.plusSeconds(2), t0.plusSeconds(5)));
    }

    @Test
    void aQueuedCommandHasItsClientAndEnqueueTimeAndARunningOneAlsoItsStart() {
        CommandId id = h.enqueue("lounge", TestSpecs.on());
        CommandStatus queued = h.queues.status(id).orElseThrow();
        h.clock.advance(Duration.ofSeconds(4));
        AtomicReference<CommandStatus> running = new AtomicReference<>();
        h.behaviour = (command, context) -> {
            running.set(h.queues.status(id).orElseThrow());
            return ok();
        };

        h.runNext("lounge");

        assertThat(queued).isEqualTo(new CommandStatus(id, "on", CommandStatus.Phase.QUEUED, null, CLIENT, t0, null,
            null));
        assertThat(running.get()).isEqualTo(new CommandStatus(id, "on", CommandStatus.Phase.RUNNING, null, CLIENT,
            t0, t0.plusSeconds(4), null));
    }

    @Test
    void aCommandDroppedBeforeItStartedHasNoStartTime() {
        CommandId id = h.enqueue("lounge", TestSpecs.volumeUp(1));
        h.clock.advance(Duration.ofSeconds(6));

        assertThat(h.runNext("lounge")).isTrue();

        assertThat(h.queues.status(id).orElseThrow()).isEqualTo(new CommandStatus(id, "volume-up",
            CommandStatus.Phase.FINAL, new Outcome.DroppedStale(), CLIENT, t0, null, t0.plusSeconds(6)));
        expectEvents(new CommandEventData(id.toString(), "volume-up", CommandEventStatus.DROPPED_STALE, null, null,
            null).withCaller(CLIENT, t0, null, t0.plusSeconds(6)));
    }

    @Test
    void aMergedCommandKeepsTheEarlierEnqueueTimeAndTheOneItFoldedInto() {
        CommandId first = h.enqueue("lounge", TestSpecs.volumeUp(1));
        h.clock.advance(Duration.ofSeconds(1));
        CommandId second = h.enqueue("lounge", TestSpecs.volumeUp(1));

        CommandStatus queued = h.queues.status(second).orElseThrow();
        h.clock.advance(Duration.ofSeconds(1));
        h.runNext("lounge");

        assertThat(queued.enqueuedAt()).isEqualTo(t0);
        assertThat(h.queues.status(first).orElseThrow()).isEqualTo(new CommandStatus(first, "volume-up",
            CommandStatus.Phase.FINAL, new Outcome.Merged(second), CLIENT, t0, null, t0.plusSeconds(1)));
        expectEvents(
            new CommandEventData(first.toString(), "volume-up", CommandEventStatus.MERGED, second.toString(), null,
                null).withCaller(CLIENT, t0, null, t0.plusSeconds(1)),
            new CommandEventData(second.toString(), "volume-up", CommandEventStatus.SUCCEEDED, null, null, null)
                    .withCaller(CLIENT, t0, t0.plusSeconds(2), t0.plusSeconds(2)));
    }

    @Test
    void aCancelledOutPairCarriesEachCommandsOwnEnqueueTime() {
        CommandId first = h.enqueue("lounge", TestSpecs.toggle());
        h.clock.advance(Duration.ofSeconds(1));
        CommandId second = h.enqueue("lounge", TestSpecs.toggle());

        expectEvents(
            new CommandEventData(first.toString(), "toggle", CommandEventStatus.SUCCEEDED, null, true, null)
                    .withCaller(CLIENT,
                t0, null, t0.plusSeconds(1)),
            new CommandEventData(second.toString(), "toggle", CommandEventStatus.SUCCEEDED, null, true, null)
                    .withCaller(CLIENT,
                t0.plusSeconds(1), null, t0.plusSeconds(1)));
    }

    @Test
    void anAbandonedCommandHasItsStartTimeAndTheTimeItWasAbandoned() {
        CommandId id = h.enqueue("lounge", TestSpecs.on());
        h.clock.advance(Duration.ofSeconds(2));
        h.behaviour = (command, context) -> {
            h.clock.advance(Duration.ofSeconds(4));
            QueueAborts.abort(h, "lounge");
            return ok();
        };

        h.runNext("lounge");

        assertThat(h.queues.status(id).orElseThrow()).isEqualTo(new CommandStatus(id, "on",
            CommandStatus.Phase.FINAL, new Outcome.Abandoned(), CLIENT, t0, t0.plusSeconds(2), t0.plusSeconds(6)));
        expectEvents(new CommandEventData(id.toString(), "on", CommandEventStatus.ABANDONED, null, null, null)
                .withCaller(CLIENT, t0, t0.plusSeconds(2), t0.plusSeconds(6)));
    }

    @Test
    void aMissingClientIsRecordedAsUnknown() {
        CommandId id = h.queues.enqueue(QueueHarness.room("lounge"), TestSpecs.on(), null);

        h.runNext("lounge");

        assertThat(h.queues.status(id).orElseThrow().clientId()).isEqualTo("unknown");
    }

    @Test
    void eachCommandOfALongerRunKeepsItsOwnTimes() {
        CommandId first = h.enqueue("lounge", TestSpecs.favourite());
        CommandId second = h.enqueue("lounge", TestSpecs.group());
        h.behaviour = (command, context) -> {
            h.clock.advance(Duration.ofSeconds(1));
            return ok();
        };

        h.runNext("lounge");
        h.runNext("lounge");

        List<CommandStatus> statuses = List.of(h.queues.status(first).orElseThrow(),
            h.queues.status(second).orElseThrow());
        assertThat(statuses).extracting(CommandStatus::startedAt).containsExactly(t0, t0.plusSeconds(1));
        assertThat(statuses).extracting(CommandStatus::finishedAt)
            .containsExactly(t0.plusSeconds(1), t0.plusSeconds(2));
        assertThat(statuses).extracting(CommandStatus::enqueuedAt).containsExactly(t0, t0);
    }
}
