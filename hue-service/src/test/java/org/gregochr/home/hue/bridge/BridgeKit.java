package org.gregochr.home.hue.bridge;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Waiter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The bridge client's test rig, for the other packages' tests: a {@link FakeBridge} over real TLS with stand-in
 * certificates, a manual clock, a parking waiter and clients wired to them. The rig itself is package-private to
 * {@code bridge}; this is its public face.
 */
public final class BridgeKit implements AutoCloseable {

    /** The bridge ID of the fixtures and the fake. */
    public static final String BRIDGE_ID = ClientRig.BRIDGE_ID;

    private static final String RESOURCE = "/clip/v2/resource";

    private final ClientRig rig;

    private BridgeKit(ClientRig rig) {
        this.rig = rig;
    }

    /**
     * Returns how long a test waits for another thread before it fails.
     *
     * @return the patience
     */
    public static Duration patience() {
        return TestPatience.PATIENCE;
    }

    /**
     * Starts a fake bridge.
     *
     * @return the kit
     * @throws Exception if the fake cannot start
     */
    public static BridgeKit start() throws Exception {
        return new BridgeKit(ClientRig.start());
    }

    /**
     * Starts a fake bridge on a manual clock whose ticker is coupled to it: {@code advance} moves both and
     * {@code jumpTo} moves only the wall clock, so a test can step the wall clock either way.
     *
     * @return the kit
     * @throws Exception if the fake cannot start
     */
    public static BridgeKit startSteppable() throws Exception {
        return new BridgeKit(ClientRig.startSteppable());
    }

    /**
     * Returns the fake bridge, to script and to read the requests of.
     *
     * @return the fake
     */
    public FakeBridge fake() {
        return rig.fake;
    }

    /**
     * Returns the manual clock every client of this kit reads.
     *
     * @return the clock
     */
    public ManualClock clock() {
        return rig.clock;
    }

    /**
     * Returns the waiter that parks on the manual clock.
     *
     * @return the waiter
     */
    public Waiter waiter() {
        return rig.waiter;
    }

    /**
     * Blocks until exactly this many callers are parked on the waiter.
     *
     * @param count how many
     * @throws InterruptedException if interrupted
     */
    public void awaitParked(int count) throws InterruptedException {
        rig.waiter.awaitParked(count);
    }

    /**
     * Blocks until at least this many distinct waits have begun on the waiter in all.
     *
     * @param count how many
     * @throws InterruptedException if interrupted
     */
    public void awaitWaits(int count) throws InterruptedException {
        rig.waiter.awaitEntries(count);
    }

    /**
     * Returns how many waits have begun in all.
     *
     * @return the count
     */
    public int waits() {
        return rig.waiter.entries();
    }

    /**
     * Blocks until some caller has begun to wait until exactly this moment.
     *
     * @param moment what the wait is for
     * @throws InterruptedException if interrupted
     */
    public void awaitWaitFor(Instant moment) throws InterruptedException {
        rig.waiter.awaitUntilRecorded(moment);
    }

    /**
     * Returns a limiter that never makes a call wait.
     *
     * @return the limiter
     */
    public BridgeLimiter freeLimiter() {
        return rig.freeLimiter();
    }

    /**
     * Returns a client with the given per-request deadline and a free limiter. It trusts the kit's root.
     *
     * @param request the deadline of one request, in real time
     * @return the client
     */
    public BridgeClient client(Duration request) {
        return rig.client(ClientRig.timings(request));
    }

    /**
     * Returns a client like {@link #client(Duration)} whose connect timeout is as generous as the test patience, so
     * a cold TLS handshake on a loaded machine cannot fail a test that is not about connecting.
     *
     * @param request the deadline of one request, in real time
     * @return the client
     */
    public BridgeClient patientClient(Duration request) {
        return rig.client(ClientRig.patientTimings(request));
    }

    /**
     * Returns the bridge's real limiter (1 s after a group call, 100 ms after a light call) on the kit's manual clock
     * and parking waiter, so a test sees every wait and moves the clock itself.
     *
     * @return the limiter
     */
    public BridgeLimiter standardLimiter() {
        return BridgeLimiter.standard(rig.clock.ticker(), rig.waiter);
    }

    /**
     * Returns a client like {@link #patientClient(Duration)} that uses the given limiter.
     *
     * @param request the deadline of one request, in real time
     * @param limiter the limiter
     * @return the client
     */
    public BridgeClient patientClient(Duration request, BridgeLimiter limiter) {
        return rig.client(ClientRig.patientTimings(request), limiter);
    }

    /**
     * Returns a client with the given deadline and limiter.
     *
     * @param request the deadline of one request, in real time
     * @param limiter the limiter
     * @return the client
     */
    public BridgeClient client(Duration request, BridgeLimiter limiter) {
        return rig.client(ClientRig.timings(request), limiter);
    }

    /**
     * Returns the pin (SHA-256 of the leaf's public key) that makes a client trust the fake without the root.
     *
     * @return the pin, in hex
     */
    public String pin() {
        return SpkiPin.hashOf(rig.leaf.certificate());
    }

    /**
     * Returns where the fake is, with the test app key.
     *
     * @return the endpoint
     */
    public BridgeEndpoint endpoint() {
        return new BridgeEndpoint(rig.fake.base(), new AppKey(ClientRig.APP_KEY));
    }

    /**
     * Returns timings whose request deadline is the given one and that otherwise are the rig's.
     *
     * @param request the per-request deadline
     * @return the timings
     */
    public static BridgeTimings timings(Duration request) {
        return ClientRig.timings(request);
    }

    /** The view {@link #caughtUp} hands on: of no read, which {@link RecordingListener} does not record. */
    static final CacheView NO_READ = new CacheView(new CacheView.Contents(List.of(), List.of(), List.of(), List.of(),
        Map.of(), Map.of(), null));

    /**
     * Makes the health component think the event stream has caught up, so the bridge counts as online.
     *
     * @param health the component
     */
    public static void caughtUp(BridgeHealth health) {
        caughtUp(health, () -> NO_READ, health.connection());
    }

    /** A catch-up of a read made with nothing lost since, on the given connection. */
    static boolean caughtUp(BridgeHealth health, Supplier<CacheView> current, long connection) {
        return health.caughtUp(current, connection, health.losses(), () -> { });
    }

    /**
     * Returns the saved full read, as a new tree a test may change.
     *
     * @return the tree
     */
    public static JsonNode fixture() {
        return Fixtures.json(Fixtures.RESOURCES);
    }

    /**
     * Returns the saved full read's text.
     *
     * @return the JSON
     */
    public static String fixtureText() {
        return Fixtures.text(Fixtures.RESOURCES);
    }

    /**
     * Builds the cache view of a full read.
     *
     * @param fullRead the response, with its {@code data} array
     * @return the view
     */
    public static CacheView view(JsonNode fullRead) {
        BridgeCache cache = new BridgeCache(BRIDGE_ID);
        cache.replace(fullRead);
        return cache.current();
    }

    /**
     * Returns the view of the saved full read.
     *
     * @return the view
     */
    public static CacheView fixtureView() {
        return view(fixture());
    }

    /**
     * Returns an object node of the bridge JSON mapper, for building a read.
     *
     * @return an empty object
     */
    public static ObjectNode newObject() {
        return BridgeJson.mapper().createObjectNode();
    }

    /**
     * Scripts the fake as a bridge that is up: one event stream that stays open and a full read that always answers
     * with the given response.
     *
     * @param fullRead the full read's JSON
     */
    public void scriptOnline(String fullRead) {
        rig.fake.enqueueAt(FakeStream.PATH, new FakeStream().reply());
        rig.fake.serveAlways(RESOURCE, FakeBridge.json(200, fullRead));
    }

    @Override
    public void close() {
        rig.close();
    }
}
