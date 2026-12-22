package org.gregochr.home.hue.command;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.hue.bridge.BridgeClient;
import org.gregochr.home.hue.bridge.BridgeHealth;
import org.gregochr.home.hue.bridge.BridgeKit;
import org.gregochr.home.hue.catalogue.CatalogueService;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.hue.catalogue.HueKinds;
import org.gregochr.home.hue.catalogue.Pins;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.command.CommandSpec;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.QueueDependencies;
import org.gregochr.home.platform.core.command.RampRunner;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.testing.TestPatience;

/**
 * The hue-service command side without Spring: the executor, the catalogue service, the platform's queues and state
 * store on a manual clock, and a bridge client wired to the fake bridge. The bridge starts online with the fixture's
 * catalogue.
 */
final class HueRig implements AutoCloseable {

    static final String GROUPED = "/clip/v2/resource/grouped_light/";
    static final String SCENE = "/clip/v2/resource/scene/";
    static final String LIGHT = "/clip/v2/resource/light/";
    /** The path of the read of every light, which a snapshot makes. */
    static final String LIGHTS = "/clip/v2/resource/light";
    static final String OK = "{\"errors\":[],\"data\":[]}";
    static final String CLIENT = "test-client";

    final BridgeKit kit;
    final SignallingScheduler scheduler;
    final StateStore store;
    final CatalogueService service;
    final BridgeHealth health;
    final BridgeClient client;
    final AtomicInteger refreshes = new AtomicInteger();
    /** How many reports the ramp watch has judged: a test that sends a report waits on it, not on the clock. */
    final AtomicInteger judged = new AtomicInteger();
    final CommandQueues queues;
    final HueExecutor executor;
    final HueRampPacer pacer;
    /** The ramp runner, or null in a rig built without ramps. */
    final RampRunner runner;

    private HueRig(BridgeKit kit, Duration request, boolean startQueues, boolean realLimiter) {
        this(kit, request, startQueues, realLimiter, false, HueExecutor.DEFAULT_MAX_RAMPS);
    }

    private HueRig(BridgeKit kit, Duration request, boolean startQueues, boolean realLimiter, boolean ramps,
            int maxRamps) {
        this.kit = kit;
        this.client = realLimiter ? kit.patientClient(request, kit.standardLimiter()) : kit.patientClient(request);
        this.scheduler = new SignallingScheduler(kit.clock());
        this.store = new StateStore(HueKinds.SERVICE, kit.clock(), scheduler, UUID.randomUUID());
        AtomicReference<CommandQueues> holder = new AtomicReference<>();
        this.service = new CatalogueService(Pins.NONE, DeviceReports.of(holder::get));
        this.health = new BridgeHealth(service);
        this.pacer = new HueRampPacer(client.limiter());
        this.executor = new HueExecutor(client, health, service, refreshes::incrementAndGet, pacer,
            maxRamps);
        QueueDependencies deps = HueRigQueues.dependencies(kit, store, scheduler, executor, service);
        this.queues = new CommandQueues(deps);
        HueRampWatch watch = new HueRampWatch(deps.ticker());
        this.runner = ramps ? new RampRunner(queues, deps, pacer, (previous, reported, ramp) -> {
            judged.incrementAndGet();
            return watch.onReport(previous, reported, ramp);
        }) : null;
        holder.set(queues);
        service.start();
        BridgeKit.caughtUp(health);
        service.cacheChanged(Fx.view());
        if (startQueues) {
            queues.start();
        }
    }

    /** A rig whose workers run, with the given real-time deadline for one request to the bridge. */
    static HueRig running(Duration request) throws Exception {
        return new HueRig(BridgeKit.start(), request, true, false);
    }

    /**
     * A rig whose workers run and whose bridge client uses the bridge's real limiter (1 s after a group call, 100 ms
     * after a light call) on manual time: a call that has to wait parks until the test moves the clock.
     */
    static HueRig limited() throws Exception {
        return new HueRig(BridgeKit.start(), TestPatience.SOCKET, true, true);
    }

    /**
     * A rig whose workers run, on a manual clock whose ticker is coupled to it: {@code advance} moves both and
     * {@code jumpTo} moves only the wall clock, so a test can step the wall clock the way an NTP step would.
     */
    static HueRig steppable(Duration request) throws Exception {
        return new HueRig(BridgeKit.startSteppable(), request, true, false);
    }

    /** As {@link #steppable}, with the bridge's real limiter, so that a call may have to wait for its turn. */
    static HueRig steppableLimited() throws Exception {
        return new HueRig(BridgeKit.startSteppable(), TestPatience.SOCKET, true, true);
    }

    /**
     * A rig whose workers run and whose ramp runner is attached, with the bridge's real limiter, on a manual clock
     * whose ticker moves with it: a ramp's calls wait on the limiter and a test steps the clock to release them.
     */
    static HueRig ramping() throws Exception {
        return ramping(HueExecutor.DEFAULT_MAX_RAMPS);
    }

    /** As {@link #ramping()}, with the service's limit on running ramps set to {@code maxRamps}. */
    static HueRig ramping(int maxRamps) throws Exception {
        return new HueRig(BridgeKit.startSteppable(), TestPatience.SOCKET, true, true, true, maxRamps);
    }

    /** A rig whose queues have no workers, so commands stay queued and can be planned and inspected. */
    static HueRig planning() throws Exception {
        return new HueRig(BridgeKit.start(), Duration.ofSeconds(5), false, false);
    }

    CommandId enqueue(ResourceId resource, CommandSpec spec) {
        return queues.enqueue(resource, spec, CLIENT);
    }

    /** Waits for the command to be final. */
    Outcome outcome(CommandId id) throws Exception {
        CommandStatus status = queues.outcomes().await(id, Duration.ofMinutes(5))
            .get(BridgeKit.patience().toSeconds(), TimeUnit.SECONDS);
        return status.outcome();
    }

    /** Waits for the command to have started, or to be final without starting; true if it installed a ramp. */
    boolean installed(CommandId id) throws Exception {
        return queues.outcomes().awaitStarted(id, Duration.ofMinutes(5))
            .get(BridgeKit.patience().toSeconds(), TimeUnit.SECONDS).installed();
    }

    Outcome.Failed failed(CommandId id) throws Exception {
        return (Outcome.Failed) outcome(id);
    }

    Outcome status(CommandId id) {
        return queues.status(id).orElseThrow().outcome();
    }

    CommandStatus.Phase phase(CommandId id) {
        return queues.status(id).orElseThrow().phase();
    }

    /** Waits for a request to a path; if none arrives, fails saying what became of the command. */
    void awaitRequestFor(CommandId id, String path) throws InterruptedException {
        try {
            kit.fake().awaitRequestsTo(path, 1);
        } catch (AssertionError e) {
            throw new AssertionError("No request reached " + path + "; command is " + queues.status(id), e);
        }
    }

    static String groupedPath(int number) {
        return GROUPED + Fx.id(number);
    }

    static String lightPath(int number) {
        return LIGHT + Fx.id(number);
    }

    static String scenePath(int number) {
        return SCENE + Fx.id(number);
    }

    @Override
    public void close() {
        if (runner != null) {
            runner.stop();
        }
        queues.shutdown(Duration.ofMillis(200));
        kit.close();
    }
}
