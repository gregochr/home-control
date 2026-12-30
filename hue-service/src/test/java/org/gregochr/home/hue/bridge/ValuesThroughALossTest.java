package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.function.BooleanSupplier;

import org.gregochr.home.hue.catalogue.CatalogueService;
import org.gregochr.home.hue.catalogue.Pins;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.state.ReportsOnline;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.FixedRandom;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.ParkingWaiter;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The rule for values (ADR-0045) through real losses, driven from outside: by what a stand-in bridge serves and by the
 * clock, which the service had before it had a name for a loss. The literals are what that service showed, run on it
 * with this same sequence. The loop's clock is its own, so moving it times out no request.
 */
class ValuesThroughALossTest {

    private final Map<String, String> latest = new ConcurrentHashMap<>();
    /** What was last named unknown, which the values are compared without. */
    private final Map<String, String> named = new ConcurrentHashMap<>();
    private final ManualClock loopClock = new ManualClock();
    private final ParkingWaiter waiter = new ParkingWaiter(loopClock);
    private ClientRig rig;
    private BridgeMonitor monitor;

    @AfterEach
    void stop() {
        monitor.close();
        rig.close();
    }

    private static String snapshot(double brightness) {
        JsonNode root = Fixtures.json(Fixtures.RESOURCES);
        for (JsonNode resource : root.path("data")) {
            if (FakeIds.GROUPED_ROOM_1.equals(resource.path("id").asString())) {
                ((ObjectNode) resource.path("dimming")).put("brightness", brightness);
            }
        }
        return root.toString();
    }

    private static String event(double brightness) {
        return "[{\"id\":\"" + FakeIds.EVENT + "\",\"type\":\"update\",\"data\":[{\"id\":\""
            + FakeIds.GROUPED_ROOM_1 + "\",\"type\":\"grouped_light\",\"dimming\":{\"brightness\":" + brightness
            + "}}]}]";
    }

    private void serve(double brightness) {
        rig.fake.serveAlways(MonitorRig.RESOURCE, FakeBridge.json(200, snapshot(brightness)));
    }

    private FakeStream stream() {
        FakeStream stream = new FakeStream();
        rig.fake.enqueueAt(FakeStream.PATH, stream.reply());
        return stream;
    }

    /** Moves the clock a second at a time until the service has done it: its backoffs are on that clock. */
    private void until(String what, BooleanSupplier done) {
        Eventually.await(what, () -> {
            if (done.getAsBoolean()) {
                return true;
            }
            loopClock.advance(Duration.ofSeconds(1));
            return false;
        });
    }

    /** Every group and the bridge, all online or none, the one room at the given brightness. */
    private void assertShown(boolean online, double room) {
        assertThat(latest).isEqualTo(shown(online, room));
    }

    private static Map<String, String> shown(boolean online, double room) {
        String up = "\"online\":" + online;
        return Map.of(
            "bridge/home", "{\"id\":\"1e83d0762f162628\"," + up
                + ",\"tls_failed\":false,\"key_rejected\":false,\"on\":true,\"unresolved\":[]}",
            "rooms/room_1", group("1c249c446cbcba6f", up, true, room, "null"),
            "zones/zone_a", group("8ff3893ca076d341", up, true, 70.0, "300"),
            "zones/zone_b", group("15077ba02e570f7b", up, false, 0.0, "null"),
            "zones/zone_c", group("09f53fe5bf34ff16", up, true, 55.5, "300"));
    }

    private static String group(String id, String online, boolean on, double brightness, String mirek) {
        return "{\"id\":\"" + id + "\"," + online + ",\"on\":" + on + ",\"brightness\":" + brightness
            + ",\"mirek\":" + mirek + ",\"active_scene\":null,\"snapshot_at\":null}";
    }

    private CatalogueService service() {
        CatalogueService service = new CatalogueService(Pins.NONE, new DeviceReports() {
            @Override
            public void register(ResourceId resource) {
            }

            @Override
            public void report(ResourceId resource, ReportsOnline reported) {
                ObjectNode tree = BridgeJson.mapper().valueToTree(reported);
                JsonNode unknown = tree.remove("unknown");
                named.put(resource.kind() + "/" + resource.key(), String.valueOf(unknown));
                latest.put(resource.kind() + "/" + resource.key(), tree.toString());
            }

            @Override
            public void occurrence(ResourceId resource, Object data) {
            }
        });
        service.start();
        return service;
    }

    @Test
    void everyValueIsWhatItWasThroughADroppedStreamAFailedReadAnOfflineBridgeAndAnOverflow()
            throws Exception {
        rig = ClientRig.start();
        CatalogueService service = service();
        monitor = new BridgeMonitor(rig.client(ClientRig.timings(TestPatience.SOCKET)),
            new BridgeCache(ClientRig.BRIDGE_ID), new BridgeHealth(service), MonitorRig.settings(3),
            new MonitorEnvironment(loopClock.ticker(), waiter, new FixedRandom(0.5), new ManualScheduler(loopClock),
                new LivenessRegistry()));
        serve(60);
        FakeStream first = stream();
        monitor.start();
        until("online", () -> latest.equals(shown(true, 60.0)));
        assertShown(true, 60.0);

        serve(40);
        FakeStream second = stream();
        Instant dropped = loopClock.instant();
        first.drop();
        waiter.awaitUntilRecorded(dropped.plus(Duration.ofSeconds(1)));
        assertShown(true, 60.0);
        assertThat(named.get("rooms/room_1")).as("the loss is real").contains("brightness");
        until("caught up", () -> latest.equals(shown(true, 40.0)));
        assertShown(true, 40.0);

        rig.fake.enqueueAt(MonitorRig.RESOURCE, FakeBridge.json(500, ""));
        serve(30);
        FakeStream third = stream();
        FakeStream fourth = stream();
        second.drop();
        until("the read fails", () -> rig.fake.requestsTo(MonitorRig.RESOURCE).size() == 3);
        third.awaitClientGone();
        assertShown(true, 40.0);
        until("the read works", () -> latest.equals(shown(true, 30.0)));
        assertShown(true, 30.0);

        rig.fake.serveAlways(MonitorRig.RESOURCE, FakeBridge.closeWithoutAnswer());
        rig.fake.serveAlways(FakeStream.PATH, FakeBridge.closeWithoutAnswer());
        fourth.drop();
        until("offline", () -> latest.equals(shown(false, 30.0)));
        assertShown(false, 30.0);
        serve(20);
        FakeStream fifth = stream();
        until("back", () -> latest.equals(shown(true, 20.0)));
        assertShown(true, 20.0);

        overflows(fifth);
    }

    /** The next stream is held at its full read, and one event more than the buffer holds is sent. */
    private void overflows(FakeStream held) throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        rig.fake.enqueueAt(MonitorRig.RESOURCE, FakeBridge.holdUntil(release, FakeBridge.json(200, snapshot(12))));
        serve(15);
        FakeStream sixth = stream();
        FakeStream seventh = stream();
        int reads = rig.fake.requestsTo(MonitorRig.RESOURCE).size();
        held.drop();
        until("the next read", () -> rig.fake.requestsTo(MonitorRig.RESOURCE).size() == reads + 1);
        for (int event = 0; event < 4; event++) {
            sixth.pushEvent(event(10 + event));
        }
        sixth.awaitClientGone();
        release.countDown();
        assertShown(true, 20.0);
        until("the recovery's read", () -> latest.equals(shown(true, 15.0)));
        assertShown(true, 15.0);
        seventh.pushEvent(event(5));
        until("the next report", () -> latest.equals(shown(true, 5.0)));
        assertShown(true, 5.0);
    }
}
