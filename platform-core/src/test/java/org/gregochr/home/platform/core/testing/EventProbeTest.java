package org.gregochr.home.platform.core.testing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.ResourceKind;
import org.gregochr.home.platform.core.state.CommandEventData;
import org.gregochr.home.platform.core.state.CommandEventStatus;
import org.gregochr.home.platform.core.state.Event;
import org.gregochr.home.platform.core.state.EventType;
import org.gregochr.home.platform.core.state.ResourceState;
import org.gregochr.home.platform.core.state.StateStore;
import org.junit.jupiter.api.Test;

class EventProbeTest {

    private final ManualScheduler scheduler = new ManualScheduler();
    private final StateStore store = new StateStore(ResourceKey.of("hue"), scheduler.clock(), scheduler,
        UUID.fromString("0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d"));
    private final ResourceId lounge = id("rooms", "lounge");
    private final ResourceId kitchen = id("rooms", "kitchen");
    private final ResourceId home = id("bridge", "home");

    private static ResourceId id(String kind, String key) {
        return new ResourceId(ResourceKey.of("hue"), ResourceKind.of(kind), ResourceKey.of(key));
    }

    private static CommandEventData command(CommandEventStatus status, String clientId) {
        return command("toggle", status, clientId);
    }

    private static CommandEventData command(String name, CommandEventStatus status, String clientId) {
        return new CommandEventData("c1", name, status, null, null, null).withCaller(clientId, null, null, null);
    }

    @Test
    void theSnapshotIsTheFirstEventOfAStream() throws InterruptedException {
        Event event = EventProbe.firstMatching(store, () -> { }, EventProbe.snapshot());

        assertThat(event.type()).isEqualTo(EventType.SNAPSHOT);
    }

    @Test
    void aStateEventIsMatchedByResourceAndByWhatItsStateSays() throws InterruptedException {
        Event event = EventProbe.firstMatching(store, () -> {
            store.update(kitchen, state -> state.withReported(Map.of("on", true)));
            store.update(lounge, state -> state.withReported(Map.of("on", false)));
            store.update(lounge, state -> state.withReported(Map.of("on", true)));
        }, EventProbe.state("rooms/lounge", state -> state.reported().equals(Map.of("on", true))));

        assertThat(event.resource()).isEqualTo("rooms/lounge");
        assertThat(event.seq()).isEqualTo(3);
    }

    @Test
    void anOccurrenceIsMatchedByResourceNotByAStateEventOfTheSameResource() throws InterruptedException {
        Event event = EventProbe.firstMatching(store, () -> {
            store.update(home, state -> state.withReported(Map.of("online", true)));
            store.publishOccurrence(kitchen, "changed");
            store.publishOccurrence(home, "changed");
        }, EventProbe.occurrence("bridge/home"));

        assertThat(event.type()).isEqualTo(EventType.OCCURRENCE);
        assertThat(event.resource()).isEqualTo("bridge/home");
        assertThat(event.seq()).isEqualTo(3);
    }

    @Test
    void aCommandIsMatchedByResourceStatusAndClient() throws InterruptedException {
        Event event = EventProbe.firstMatching(store, () -> {
            store.publishCommand(lounge, command(CommandEventStatus.FAILED, "deck"));
            store.publishCommand(kitchen, command(CommandEventStatus.SUCCEEDED, "deck"));
            store.publishCommand(lounge, command(CommandEventStatus.SUCCEEDED, "other"));
            store.publishCommand(lounge, command("on", CommandEventStatus.SUCCEEDED, "deck"));
            store.publishCommand(lounge, command(CommandEventStatus.SUCCEEDED, "deck"));
        }, EventProbe.command("rooms/lounge", "toggle", CommandEventStatus.SUCCEEDED, "deck"));

        assertThat(event.seq()).isEqualTo(5);
    }

    @Test
    void nothingIsInFlightOnceTheLastPendingCommandHasFinished() {
        store.update(lounge, state -> new ResourceState(null, null, "c1", null));
        Thread.ofVirtual().start(() -> store.update(lounge, state -> new ResourceState(null, null, null, null)));

        EventProbe.awaitNoneInFlight(store);

        assertThat(store.get(lounge).pendingCommandId()).isNull();
    }

    @Test
    void ofTwoMatchingEventsTheEarlierIsReturned() throws InterruptedException {
        Event event = EventProbe.firstMatching(store, () -> {
            store.publishCommand(lounge, command(CommandEventStatus.SUCCEEDED, "deck"));
            store.publishCommand(lounge, command(CommandEventStatus.SUCCEEDED, "deck"));
        }, EventProbe.command("rooms/lounge", "toggle", CommandEventStatus.SUCCEEDED, "deck"));

        assertThat(event.seq()).isEqualTo(1);
    }

    @Test
    void anEventThatNeverComesFailsTheProbeAtTheBoundGiven() {
        assertThatThrownBy(() -> EventProbe.firstMatching(store, () -> { }, EventProbe.occurrence("bridge/home"),
            Duration.ofMillis(200))).isInstanceOf(AssertionError.class).hasMessageContaining("PT0.2S");

        assertThat(store.subscriberCount()).isZero();
    }

    @Test
    void aPredicateThatThrowsFailsTheProbeAndLeavesNoSubscriber() {
        assertThatThrownBy(() -> EventProbe.firstMatching(store, () -> { }, event -> {
            throw new IllegalStateException("boom");
        })).isInstanceOf(AssertionError.class).hasRootCauseMessage("boom");

        assertThat(store.subscriberCount()).isZero();
    }

    @Test
    void theSubscriberIsClosedWhenTheTriggerFails() {
        assertThatThrownBy(() -> EventProbe.firstMatching(store, () -> {
            throw new IllegalStateException("trigger");
        }, EventProbe.snapshot())).isInstanceOf(IllegalStateException.class);

        assertThat(store.subscriberCount()).isZero();
    }
}
