package org.gregochr.home.hue.bridge;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;

import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.testing.AdvancingWaiter;
import org.gregochr.home.platform.core.testing.FixedRandom;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.ParkingWaiter;
import org.gregochr.home.platform.core.testing.TestPatience;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * A bridge monitor wired to a {@link FakeBridge} over a {@link ClientRig}: manual time, a loop waiter that parks, a
 * manual scheduler, a real liveness registry and a recording listener. The loop's own waiter is separate from the
 * client's, so a test reads each one's waits on its own.
 */
final class MonitorRig implements AutoCloseable {

    static final String RESOURCE = "/clip/v2/resource";
    static final String GROUPED_LIGHT = RESOURCE + "/grouped_light";
    static final String SCENE = RESOURCE + "/scene";
    static final String BRIDGE = RESOURCE + "/bridge";
    static final String OK = "{\"errors\":[],\"data\":[]}";
    static final Duration SLICE = Duration.ofSeconds(10);

    final ClientRig rig;
    final RecordingListener listener = new RecordingListener();
    final BridgeCache cache = new BridgeCache(ClientRig.BRIDGE_ID);
    final BridgeHealth health = new BridgeHealth(listener);
    final ParkingWaiter loopWaiter;
    final ManualScheduler scheduler;
    final LivenessRegistry liveness = new LivenessRegistry();
    final BridgeClient client;
    final BridgeClient probeClient;
    final BridgeMonitor monitor;

    private MonitorRig(ClientRig rig, BridgeTimings timings, BridgeTimings probeTimings, MonitorSettings settings) {
        this.rig = rig;
        this.loopWaiter = new ParkingWaiter(rig.clock);
        this.scheduler = new ManualScheduler(rig.clock);
        this.client = rig.client(timings);
        this.probeClient = rig.client(probeTimings);
        this.monitor = new BridgeMonitor(client, probeClient, cache, health, settings, new MonitorEnvironment(
            rig.clock.ticker(), loopWaiter, new FixedRandom(0.5), scheduler, liveness));
    }

    static StreamSettings stream(int bufferSize) {
        return new StreamSettings(bufferSize, Duration.ofSeconds(1), Duration.ofSeconds(60), Duration.ofSeconds(60),
            SLICE, Duration.ofSeconds(60), Duration.ofSeconds(1));
    }

    static MonitorSettings settings(int bufferSize) {
        return new MonitorSettings(stream(bufferSize), Duration.ofSeconds(30), Duration.ofMinutes(5));
    }

    /** A rig with a generous request deadline, so no test of the loop depends on real time. */
    static MonitorRig create(int bufferSize) throws Exception {
        BridgeTimings generous = ClientRig.timings(TestPatience.SOCKET);
        return new MonitorRig(ClientRig.start(), generous, generous, settings(bufferSize));
    }

    /**
     * A rig whose probe has its own client with a short real-time request deadline, while the loop and the
     * reconciliation keep a generous one, so only the probe's calls can time out.
     */
    static MonitorRig createWithShortProbe(int bufferSize, BridgeTimings probeTimings) throws Exception {
        return new MonitorRig(ClientRig.start(), ClientRig.timings(TestPatience.SOCKET), probeTimings,
            settings(bufferSize));
    }

    /**
     * A rig on a manual clock whose ticker is coupled to it, so that a test can step the wall clock either way with
     * {@code jumpTo} while {@code advance} moves both, as real time does.
     */
    static MonitorRig createSteppable(int bufferSize) throws Exception {
        BridgeTimings generous = ClientRig.timings(TestPatience.SOCKET);
        return new MonitorRig(ClientRig.startSteppable(), generous, generous, settings(bufferSize));
    }

    static MonitorRig create(MonitorSettings settings) throws Exception {
        BridgeTimings generous = ClientRig.timings(TestPatience.SOCKET);
        return new MonitorRig(ClientRig.start(), generous, generous, settings);
    }

    /** The full read, as the fixture has it. */
    static String snapshot() {
        return Fixtures.text(Fixtures.RESOURCES);
    }

    /** The full read with one light's brightness changed. */
    static String snapshotWithBrightness(String lightId, double brightness) {
        JsonNode root = Fixtures.json(Fixtures.RESOURCES);
        for (JsonNode resource : root.path("data")) {
            if (lightId.equals(resource.path("id").asString())) {
                ((ObjectNode) resource.path("dimming")).put("brightness", brightness);
            }
        }
        return root.toString();
    }

    /** A grouped-light read with one group's brightness changed. */
    static String groupedLights(String groupedId, double brightness) {
        JsonNode root = Fixtures.json(Fixtures.RESOURCES);
        List<JsonNode> kept = new java.util.ArrayList<>();
        for (JsonNode resource : root.path("data")) {
            if ("grouped_light".equals(resource.path("type").asString())) {
                if (groupedId.equals(resource.path("id").asString())) {
                    ((ObjectNode) resource.path("dimming")).put("brightness", brightness);
                }
                kept.add(resource);
            }
        }
        ObjectNode response = BridgeJson.mapper().createObjectNode();
        response.putArray("errors");
        response.putArray("data").addAll(kept);
        return response.toString();
    }

    /** The full read as another bridge would give it. */
    static String snapshotOfBridge(String bridgeId) {
        JsonNode root = Fixtures.json(Fixtures.RESOURCES);
        for (JsonNode resource : root.path("data")) {
            if ("bridge".equals(resource.path("type").asString())) {
                ((ObjectNode) resource).put("bridge_id", bridgeId);
            }
        }
        return root.toString();
    }

    /** A read of one resource type, as the fixture has it. */
    static String read(String type) {
        JsonNode root = Fixtures.json(Fixtures.RESOURCES);
        ObjectNode response = BridgeJson.mapper().createObjectNode();
        response.putArray("errors");
        for (JsonNode resource : root.path("data")) {
            if (type.equals(resource.path("type").asString())) {
                response.withArray("data").add(resource);
            }
        }
        return response.toString();
    }

    /** An update event for one light's brightness. */
    static String brightnessEvent(String lightId, double brightness) {
        return "[{\"id\":\"" + FakeIds.EVENT + "\",\"type\":\"update\",\"data\":[{\"id\":\"" + lightId
            + "\",\"type\":\"light\",\"dimming\":{\"brightness\":" + brightness + "}}]}]";
    }

    double brightness(String lightId) {
        return cache.current().lights().stream().filter(light -> light.id().equals(lightId)).findFirst()
            .orElseThrow().dimming().brightness();
    }

    /** Scripts streams and a full read, starts the monitor and waits until it is online. */
    FakeStream startOnline(String snapshot, FakeStream... later) throws InterruptedException {
        FakeStream first = new FakeStream();
        rig.fake.enqueueAt(FakeStream.PATH, first.reply());
        for (FakeStream stream : later) {
            rig.fake.enqueueAt(FakeStream.PATH, stream.reply());
        }
        rig.fake.serveAlways(RESOURCE, FakeBridge.json(200, snapshot));
        monitor.start();
        listener.awaitCount("online:true", 1);
        return first;
    }

    /**
     * Opens a stream and reads everything once on throwaway state, so that both HTTP clients have a warm TLS
     * connection and the first test of a short real-time deadline does not pay for a cold handshake.
     */
    void warm() throws Exception {
        FakeStream stream = new FakeStream();
        rig.fake.enqueueAt(FakeStream.PATH, stream.reply());
        rig.fake.serveAlways(RESOURCE, FakeBridge.json(200, snapshot()));
        EventStreamSubscriber subscriber = new EventStreamSubscriber(
            new EventBuffer(1, new AdvancingWaiter(rig.clock)), 1_000);
        client.streamOpener().open(subscriber);
        stream.awaitConnected();
        subscriber.cancel();
        client.getAll(rig.farDeadline());
        probeClient.getAll(rig.farDeadline());
    }

    /** Frees every held reply, so the fake never fails a test for a reply that was never released. */
    void releaseAll(CountDownLatch... latches) {
        for (CountDownLatch latch : latches) {
            latch.countDown();
        }
    }

    @Override
    public void close() {
        monitor.close();
        rig.close();
    }
}
