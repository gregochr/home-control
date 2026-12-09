package org.gregochr.home.hue.bridge;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.gregochr.home.platform.core.testing.FixedRandom;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.ParkingWaiter;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Waiter;

/**
 * A bridge client wired to a {@link FakeBridge} over real TLS on 127.0.0.1, with stand-in certificates, a manual
 * clock and a {@link ParkingWaiter}. Calls that would wait park instead; HTTP deadlines still run on real time.
 */
final class ClientRig implements AutoCloseable {

    static final String APP_KEY = "test-app-key-0000";
    static final String BRIDGE_ID = "0000000000000000";
    static final Duration PATIENCE = TestPatience.NETWORK;

    final ManualClock clock = new ManualClock();
    final ParkingWaiter waiter = new ParkingWaiter(clock);
    final TestPki.Issued root;
    final TestPki.Issued leaf;
    final FakeBridge fake;

    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final List<BridgeClient> clients = new ArrayList<>();

    private ClientRig(TestPki.Issued root, TestPki.Issued leaf, FakeBridge fake) {
        this.root = root;
        this.leaf = leaf;
        this.fake = fake;
    }

    /*
     * The first TLS exchange in a JVM loads and compiles a great deal, and under mutation testing on a busy runner
     * that can take seconds. Doing one throwaway exchange when this class is first used keeps that cost out of the
     * real-time waits of the tests.
     */
    static {
        warmJvm();
    }

    private static void warmJvm() {
        try (ClientRig rig = start()) {
            rig.client(timings(Duration.ofSeconds(20))).getAll(rig.farDeadline());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            // Best effort: a failed warm-up only means the first test pays for the cold start itself.
            System.getLogger(ClientRig.class.getName()).log(System.Logger.Level.WARNING, "JVM warm-up failed", e);
        }
    }

    static ClientRig start() throws Exception {
        TestPki.Issued root = TestPki.root("Stand-in Root");
        TestPki.Issued leaf = TestPki.leaf(root, BRIDGE_ID, TestPki.LEAF_FROM, TestPki.LEAF_TO);
        return new ClientRig(root, leaf, FakeBridge.start(leaf));
    }

    /** A rig on a manual clock whose ticker is coupled to it, so that a test can step the wall clock either way. */
    static ClientRig startSteppable() throws Exception {
        ClientRig rig = start();
        rig.clock.coupleTicker(new ManualTicker());
        return rig;
    }

    static BridgeTimings timings(Duration request) {
        return new BridgeTimings(Duration.ofSeconds(2), request, Duration.ofSeconds(5), Duration.ofMillis(250),
            Duration.ofSeconds(2), 4L * 1024 * 1024);
    }

    static BridgeTimings patientTimings(Duration request) {
        return new BridgeTimings(TestPatience.NETWORK, request, Duration.ofSeconds(5), Duration.ofMillis(250),
            Duration.ofSeconds(2), 4L * 1024 * 1024);
    }

    /** A limiter on this rig's ticker and waiter, with the given spacings. */
    BridgeLimiter limiter(Duration groupSpacing, Duration lightSpacing) {
        return new BridgeLimiter(clock.ticker(), waiter, groupSpacing, lightSpacing);
    }

    BridgeLimiter freeLimiter() {
        return new BridgeLimiter(clock.ticker(), waiter, Duration.ZERO, Duration.ZERO);
    }

    BridgeClient client(BridgeTimings timings) {
        return client(timings, freeLimiter(), 0.5, trust(null));
    }

    BridgeClient client(BridgeTimings timings, BridgeLimiter limiter) {
        return client(timings, limiter, 0.5, trust(null));
    }

    BridgeClient client(BridgeTimings timings, BridgeLimiter limiter, double random, BridgeTrust trust) {
        BridgeClient client = new BridgeClient(BridgeHttpClients.create(trust, timings.connect()),
            new BridgeEndpoint(fake.base(), new AppKey(APP_KEY)), timings, time(random), limiter);
        clients.add(client);
        return client;
    }

    /** A client on HTTP clients that already exist, so that a second client can reuse a warm connection. */
    BridgeClient clientOn(BridgeHttpClients shared, BridgeTimings timings) {
        BridgeClient client = new BridgeClient(shared, new BridgeEndpoint(fake.base(), new AppKey(APP_KEY)), timings,
            time(0.5), freeLimiter());
        clients.add(client);
        return client;
    }

    /** What a client takes from its surroundings: this rig's clock, its ticker, its waiter and a fixed jitter. */
    BridgeTime time(double random) {
        return new BridgeTime(clock, clock.ticker(), waiter, new FixedRandom(random));
    }

    /** A client that waits through the given waiter instead of the rig's. */
    BridgeClient clientWaiting(Waiter waiting, BridgeTimings timings, BridgeLimiter limiter) {
        BridgeClient client = new BridgeClient(httpClients(timings), new BridgeEndpoint(fake.base(),
            new AppKey(APP_KEY)), timings, new BridgeTime(clock, clock.ticker(), waiting, new FixedRandom(0.5)),
            limiter);
        clients.add(client);
        return client;
    }

    BridgeHttpClients httpClients(BridgeTimings timings) {
        return BridgeHttpClients.create(trust(null), timings.connect());
    }

    BridgeTrust trust(String pin) {
        return new BridgeTrust(BridgeSettings.of("127.0.0.1", BRIDGE_ID, pin), clock, List.of(root.certificate()));
    }

    <T> Future<T> async(Callable<T> call) {
        return executor.submit(call);
    }

    /** A deadline the given time from now on this rig's ticker, the one every client and limiter of the rig reads. */
    Deadline deadlineIn(Duration length) {
        return Deadline.after(clock.ticker(), length);
    }

    Deadline farDeadline() {
        return deadlineIn(Duration.ofHours(1));
    }

    @Override
    public void close() {
        clients.forEach(BridgeClient::close);
        fake.close();
        executor.shutdownNow();
    }
}
