package org.gregochr.home.platform.core.state;

import java.time.Instant;
import java.util.UUID;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.ResourceKind;

/** Shared names and builders for the state tests. */
final class TestData {

    static final ResourceKey HUE = ResourceKey.of("hue");
    static final UUID EPOCH = UUID.fromString("0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d");
    static final Instant NOW = Instant.parse("2026-12-05T10:00:00Z");

    private TestData() {
    }

    static ResourceId room(String key) {
        return new ResourceId(HUE, ResourceKind.of("rooms"), ResourceKey.of(key));
    }

    /** A {@code state} event for {@code rooms/<key>} with the given {@code seq}. */
    static Event stateEvent(long seq, String key) {
        return event(EventType.STATE, seq, "rooms/" + key, new ResourceState("on-" + seq, null, null, null));
    }

    static Event event(EventType type, long seq, String resource, Object data) {
        return new Event(type, HUE, resource, seq, EPOCH.toString(), NOW, data);
    }

    static CommandEventData outcome(String commandId) {
        return new CommandEventData(commandId, "on", CommandEventStatus.SUCCEEDED, null, null, null);
    }
}
