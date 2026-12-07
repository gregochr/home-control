package org.gregochr.home.hue.command;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.hue.bridge.BridgeClient;
import org.gregochr.home.hue.bridge.BridgeHealth;
import org.gregochr.home.hue.bridge.BridgeKit;
import org.gregochr.home.hue.catalogue.CatalogueService;
import org.gregochr.home.hue.catalogue.DeviceSink;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.hue.catalogue.HueKinds;
import org.gregochr.home.hue.catalogue.Pins;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.CommandSpec;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.state.StateStore;

/**
 * The hue-service command side without Spring: the executor, the catalogue service, the platform's queues and state
 * store on a manual clock, and a bridge client wired to the fake bridge. The bridge starts online with the fixture's
 * catalogue.
 */
final class HueRig implements AutoCloseable {

    static final String GROUPED = "/clip/v2/resource/grouped_light/";
    static final String SCENE = "/clip/v2/resource/scene/";
    static final String OK = "{\"errors\":[],\"data\":[]}";
    static final String CLIENT = "test-client";
    private static final int WARM_CONNECTIONS = 2;

    final BridgeKit kit;
    final SignallingScheduler scheduler;
    final StateStore store;
    final CatalogueService service;
    final BridgeHealth health;
    final BridgeClient client;
    final AtomicInteger refreshes = new AtomicInteger();
    final CommandQueues queues;
    final HueExecutor executor;

    private HueRig(BridgeKit kit, Duration request, boolean startQueues) {
        this.kit = kit;
        this.client = kit.client(request);
        this.scheduler = new SignallingScheduler(kit.clock());
        this.store = new StateStore(HueKinds.SERVICE, kit.clock(), scheduler, UUID.randomUUID());
        AtomicReference<CommandQueues> holder = new AtomicReference<>();
        DeviceSink sink = new RigSink(holder, store);
        this.service = new CatalogueService(Pins.NONE, sink);
        this.health = new BridgeHealth(service);
        this.executor = new HueExecutor(client, health, service, holder::get, refreshes::incrementAndGet);
        this.queues = RigSink.queues(kit, store, scheduler, executor, service);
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
        HueRig rig = new HueRig(BridgeKit.start(), request, true);
        Warmup.connections(rig.kit, rig.client, WARM_CONNECTIONS);
        return rig;
    }

    /** A rig whose queues have no workers, so commands stay queued and can be planned and inspected. */
    static HueRig planning() throws Exception {
        return new HueRig(BridgeKit.start(), Duration.ofSeconds(5), false);
    }

    CommandId enqueue(ResourceId resource, CommandSpec spec) {
        return queues.enqueue(resource, spec, CLIENT);
    }

    /** Waits for the command to be final. */
    Outcome outcome(CommandId id) throws InterruptedException, ExecutionException, TimeoutException {
        CommandStatus status = queues.outcomes().await(id, Duration.ofMinutes(5))
            .get(BridgeKit.patience().toSeconds(), TimeUnit.SECONDS);
        return status.outcome();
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

    static String scenePath(int number) {
        return SCENE + Fx.id(number);
    }

    @Override
    public void close() {
        queues.shutdown(Duration.ofMillis(200));
        kit.close();
    }
}
