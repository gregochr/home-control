package org.gregochr.home.platform.core.state;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.gregochr.home.platform.core.ResourceKey;
import org.junit.jupiter.api.Test;

class ResourceStateTest {

    @Test
    void emptyHasNothing() {
        assertThat(ResourceState.EMPTY.reported()).isNull();
        assertThat(ResourceState.EMPTY.desired()).isNull();
        assertThat(ResourceState.EMPTY.pendingCommandId()).isNull();
    }

    @Test
    void anEmptyDesiredMapBecomesNull() {
        assertThat(new ResourceState("x", Map.of(), null).desired()).isNull();
        assertThat(new ResourceState("x", Map.of(), null)).isEqualTo(new ResourceState("x", null, null));
    }

    @Test
    void desiredIsCopiedInOrderAndReadOnly() {
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("power", true);
        source.put("brightness", 40);
        ResourceState state = new ResourceState(null, source, null);
        source.put("later", 1);
        assertThat(state.desired()).containsExactly(Map.entry("power", true), Map.entry("brightness", 40));
        assertThatThrownBy(() -> state.desired().put("x", 1)).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void withersChangeOnlyTheirOwnPart() {
        ResourceState base = new ResourceState("r", Map.of("power", true), "c1");
        assertThat(base.withReported("r2")).isEqualTo(new ResourceState("r2", Map.of("power", true), "c1"));
        assertThat(base.withDesired(Map.of("power", false)))
            .isEqualTo(new ResourceState("r", Map.of("power", false), "c1"));
        assertThat(base.withDesired(null)).isEqualTo(new ResourceState("r", null, "c1"));
        assertThat(base.withPendingCommandId("c2")).isEqualTo(new ResourceState("r", Map.of("power", true), "c2"));
        assertThat(base.withPendingCommandId(null)).isEqualTo(new ResourceState("r", Map.of("power", true), null));
    }

    @Test
    void statesWithDifferentPartsAreNotEqual() {
        ResourceState base = new ResourceState("r", Map.of("power", true), "c1");
        assertThat(base).isEqualTo(new ResourceState("r", new HashMap<>(Map.of("power", true)), "c1"));
        assertThat(base).isNotEqualTo(new ResourceState("r2", Map.of("power", true), "c1"));
        assertThat(base).isNotEqualTo(new ResourceState("r", Map.of("power", false), "c1"));
        assertThat(base).isNotEqualTo(new ResourceState("r", Map.of("power", true), "c2"));
    }

    @Test
    void snapshotDataIsSortedByPathAndReadOnly() {
        Map<String, ResourceState> source = new HashMap<>();
        source.put("rooms/lounge", ResourceState.EMPTY);
        source.put("rooms/kitchen", ResourceState.EMPTY);
        source.put("zones/cinema", ResourceState.EMPTY);
        SnapshotData data = new SnapshotData(source);
        source.put("rooms/later", ResourceState.EMPTY);
        assertThat(data.resources().keySet()).containsExactly("rooms/kitchen", "rooms/lounge", "zones/cinema");
        assertThatThrownBy(() -> data.resources().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void eventIdIsEpochDashSeq() {
        Event event = TestData.stateEvent(42, "lounge");
        assertThat(event.id()).isEqualTo("0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d-42");
    }

    @Test
    void aSnapshotHasNoResourceAndEveryOtherEventHasOne() {
        SnapshotData data = new SnapshotData(Map.of());
        assertThat(TestData.event(EventType.SNAPSHOT, 1, null, data).resource()).isNull();
        assertThatIllegalArgumentException()
            .isThrownBy(() -> TestData.event(EventType.SNAPSHOT, 1, "rooms/lounge", data))
            .withMessage("Only a snapshot has no resource, and a snapshot never has one");
        for (EventType type : List.of(EventType.STATE, EventType.OCCURRENCE, EventType.COMMAND)) {
            assertThatIllegalArgumentException().isThrownBy(() -> TestData.event(type, 1, null, data))
                .withMessage("Only a snapshot has no resource, and a snapshot never has one");
        }
    }

    @Test
    void eventsNeedTheirOtherParts() {
        String epoch = TestData.EPOCH.toString();
        ResourceKey hue = TestData.HUE;
        Instant now = TestData.NOW;
        assertThatNullPointerException().isThrownBy(() -> new Event(null, hue, "a/b", 1, epoch, now, "d"))
            .withMessage("type");
        assertThatNullPointerException()
            .isThrownBy(() -> new Event(EventType.STATE, null, "a/b", 1, epoch, now, "d")).withMessage("service");
        assertThatNullPointerException()
            .isThrownBy(() -> new Event(EventType.STATE, hue, "a/b", 1, null, now, "d")).withMessage("epoch");
        assertThatNullPointerException()
            .isThrownBy(() -> new Event(EventType.STATE, hue, "a/b", 1, epoch, null, "d")).withMessage("ts");
        assertThatNullPointerException()
            .isThrownBy(() -> new Event(EventType.STATE, hue, "a/b", 1, epoch, now, null)).withMessage("data");
    }

    @Test
    void commandEventDataNeedsItsRequiredParts() {
        CommandEventStatus ok = CommandEventStatus.SUCCEEDED;
        assertThatNullPointerException().isThrownBy(() -> new CommandEventData(null, "on", ok, null, null, null))
            .withMessage("commandId");
        assertThatNullPointerException().isThrownBy(() -> new CommandEventData("c", null, ok, null, null, null))
            .withMessage("command");
        assertThatNullPointerException().isThrownBy(() -> new CommandEventData("c", "on", null, null, null, null))
            .withMessage("status");
    }

    @Test
    void wireNamesAreFixed() {
        assertThat(List.of(EventType.values())).extracting(EventType::wire)
            .containsExactly("snapshot", "state", "occurrence", "command");
        assertThat(List.of(CommandEventStatus.values())).extracting(CommandEventStatus::wire)
            .containsExactly("succeeded", "failed", "dropped_stale", "abandoned", "superseded", "merged");
    }
}
