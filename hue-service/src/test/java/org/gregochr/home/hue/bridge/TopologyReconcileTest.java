package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The wider read a command starts when the bridge says a resource is gone: rooms, zones, devices, lights, grouped
 * lights and scenes, so a room or zone whose delete event was lost leaves the cache, and a live event is never undone.
 */
class TopologyReconcileTest {

    private static final String ROOM = MonitorRig.RESOURCE + "/room";
    private static final String ZONE = MonitorRig.RESOURCE + "/zone";
    private static final String DEVICE = MonitorRig.RESOURCE + "/device";
    private static final String LIGHT = MonitorRig.RESOURCE + "/light";

    private final CountDownLatch release = new CountDownLatch(1);
    private final BridgeCache cache = new BridgeCache(ClientRig.BRIDGE_ID);
    private final BridgeHealth health = new BridgeHealth(new RecordingListener());
    private ClientRig rig;
    private Reconciler reconciler;

    @BeforeEach
    void readTheFixture() throws Exception {
        rig = ClientRig.start();
        reconciler = new Reconciler(rig.client(ClientRig.timings(TestPatience.NETWORK)), cache, health);
        cache.replace(Fixtures.json(Fixtures.RESOURCES));
        serveEveryType(null);
    }

    @AfterEach
    void stop() {
        release.countDown();
        rig.close();
    }

    /** The bridge answers every type as the fixture has it, except for the resource with this id, if any. */
    private void serveEveryType(String deletedId) {
        for (String type : List.of("room", "zone", "device", "light", "grouped_light", "scene")) {
            rig.fake.serveAlways(MonitorRig.RESOURCE + "/" + type, FakeBridge.json(200, without(type, deletedId)));
        }
    }

    private static String without(String type, String id) {
        JsonNode read = BridgeJson.mapper().readTree(MonitorRig.read(type));
        ArrayNode data = (ArrayNode) read.path("data");
        for (int index = data.size() - 1; index >= 0; index--) {
            if (data.get(index).path("id").asString().equals(id)) {
                data.remove(index);
            }
        }
        return read.toString();
    }

    private static CacheEvent add(String type, String id) {
        ObjectNode resource = BridgeJson.mapper().createObjectNode();
        resource.put("id", id).put("type", type);
        resource.putObject("metadata").put("name", "Fresh");
        resource.putArray("children");
        resource.putArray("services");
        return new CacheEvent(CacheEvent.Kind.ADD, resource);
    }

    @Test
    void theWiderReadAsksForEachTypeOnceInOrder() {
        reconciler.runTopology();

        assertThat(rig.fake.requests()).extracting(FakeBridge.Recorded::path).containsExactly(ROOM, ZONE, DEVICE,
            LIGHT, MonitorRig.GROUPED_LIGHT, MonitorRig.SCENE);
    }

    @Test
    void theRoutineReadStaysOnGroupedLightsAndScenes() {
        reconciler.run();

        assertThat(rig.fake.requests()).extracting(FakeBridge.Recorded::path).containsExactly(
            MonitorRig.GROUPED_LIGHT, MonitorRig.SCENE);
    }

    @Test
    void aRoomDeletedWithItsEventLostLeavesTheCacheAndTheOthersStay() {
        String deleted = cache.current().rooms().get(0).id();
        int rooms = cache.current().rooms().size();
        int zones = cache.current().zones().size();
        serveEveryType(deleted);

        reconciler.runTopology();

        assertThat(cache.current().rooms()).hasSize(rooms - 1).noneMatch(room -> room.id().equals(deleted));
        assertThat(cache.current().zones()).hasSize(zones);
    }

    @Test
    void aTopologyReadThatFindsALostDeleteForcesTheStreamToReconnectAndOneThatFindsNothingDoesNot() {
        AtomicInteger reconnects = new AtomicInteger();
        health.onForcedReconnect(reconnects::incrementAndGet);

        reconciler.runTopology();
        assertThat(reconnects).as("nothing differed").hasValue(0);

        serveEveryType(cache.current().rooms().get(0).id());
        reconciler.runTopology();
        assertThat(reconnects).as("the stream missed a delete").hasValue(1);
    }

    @Test
    void aZoneDeletedWithItsEventLostLeavesTheCacheAndTheOthersStay() {
        String deleted = cache.current().zones().get(0).id();
        int rooms = cache.current().rooms().size();
        int zones = cache.current().zones().size();
        serveEveryType(deleted);

        reconciler.runTopology();

        assertThat(cache.current().zones()).hasSize(zones - 1).noneMatch(zone -> zone.id().equals(deleted));
        assertThat(cache.current().rooms()).hasSize(rooms);
    }

    @Test
    void theMergeOfARoomReadRemovesWhatTheReadLacksAndNothingOfAnotherType() {
        String deleted = cache.current().rooms().get(0).id();
        int lights = cache.current().lights().size();

        OptionalInt differences = cache.reconcile("room", BridgeJson.mapper().readTree(without("room", deleted)),
            cache.version());

        assertThat(differences).hasValue(1);
        assertThat(cache.current().rooms()).noneMatch(room -> room.id().equals(deleted));
        assertThat(cache.current().lights()).hasSize(lights);
    }

    @Test
    void aLiveAddWhileTheReadIsInFlightIsNotUndoneByTheOlderRead() throws Exception {
        rig.fake.enqueueAt(ROOM, FakeBridge.holdUntil(release, FakeBridge.json(200, MonitorRig.read("room"))));
        Future<?> running = rig.async(() -> {
            reconciler.runTopology();
            return null;
        });
        rig.fake.awaitRequestsTo(ROOM, 1);

        cache.apply(List.of(add("room", "11111111-1111-1111-1111-111111111111")));
        release.countDown();
        running.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);

        assertThat(cache.current().rooms()).as("the added room survives the older read")
            .anyMatch(room -> room.id().equals("11111111-1111-1111-1111-111111111111"));
    }

    @Test
    void aReadOlderThanALiveAddIsDroppedNotMerged() {
        long before = cache.version();
        String added = "22222222-2222-2222-2222-222222222222";
        cache.apply(List.of(add("zone", added)));

        OptionalInt differences = cache.reconcile("zone", BridgeJson.mapper().readTree(MonitorRig.read("zone")),
            before);

        assertThat(differences).isEmpty();
        assertThat(cache.current().zones()).anyMatch(zone -> zone.id().equals(added));
    }
}
