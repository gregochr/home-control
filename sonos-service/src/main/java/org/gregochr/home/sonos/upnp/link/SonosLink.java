package org.gregochr.home.sonos.upnp.link;

import java.time.Clock;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import org.gregochr.home.platform.core.liveness.Liveness;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.sonos.device.DeviceStatus;
import org.gregochr.home.sonos.device.HouseholdStatus;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;

/**
 * The half of the Sonos client that runs on its own threads: discovery, the topology cache, player health, GENA
 * subscriptions, the NOTIFY listener, coalesced full reads, the probe and reconciliation. It has no Spring
 * dependency; 4c starts and stops it from lifecycle phases in the order STEP-4 gives: {@link #stopScheduling()},
 * then (after the platform drains its queues) {@link #unsubscribeAll()}, then {@link #stopListener()}. There is no
 * JVM shutdown hook.
 */
public final class SonosLink implements AutoCloseable {

    /** The name the link's liveness check is registered under. */
    public static final String LINK_CHECK = "sonos-link";
    /** The name the NOTIFY listener's liveness check is registered under. */
    public static final String LISTENER_CHECK = "sonos-notify-listener";

    private final LinkSettings settings;
    private final Clock clock;
    private final Scheduler scheduler;
    private final Executor executor;
    private final LinkCore core;
    private final HouseholdState household = new HouseholdState();
    private final LinkLiveness liveness;
    private final Eventing eventing;
    private final Bootstrap bootstrap;
    private final Recovery recovery;
    private final List<ScheduledHandle> handles = new CopyOnWriteArrayList<>();
    private volatile boolean stopped;

    private SonosLink(LinkSettings settings, Clock clock, Scheduler scheduler, Executor executor,
                      SsdpChannel channel, SpeakerAddresses addresses, SpeakerEndpointPolicy policy) {
        this.settings = settings;
        this.clock = clock;
        this.scheduler = scheduler;
        this.executor = executor;
        LinkTimings timings = settings.timings();
        this.core = new LinkCore(settings, clock, executor, policy, this::householdStatus, this::deviceStatus);
        this.eventing = new Eventing(settings, clock, scheduler, executor, addresses, core.health, core.cache,
            core.hub, core.reads::request, core.applied, core.told);
        core.hub.add(new LinkReactions(core.health, core.cache, core.anchors, eventing.subscriptions(), executor,
            core.reads::request, this::probeNew));
        this.liveness = new LinkLiveness(clock, timings.livenessWindow());
        HouseholdFinder finder = new HouseholdFinder(new SsdpSearch(channel, clock, policy, timings.ssdpSends(),
            timings.ssdpInterval(), timings.ssdpWindow()), core.calls, settings.seeds(), policy, clock,
            timings.confirmTimeout());
        this.bootstrap = new Bootstrap(finder, household, settings.householdPin(), core.cache, core.transport,
            scheduler, executor, clock, timings, core.hub::householdChanged);
        this.recovery = new Recovery(core.transport, core.cache, core.health, core.anchors, core.told,
            core.reads::request, executor, scheduler, clock, timings);
        core.hub.onOverflow(recovery::onOverflow);
    }

    /**
     * Builds the link. Nothing runs until {@link #start()}.
     *
     * @param settings the configuration
     * @param clock the clock every deadline is read from
     * @param scheduler runs the delayed and repeating work (each task only hands off to the executor)
     * @param executor runs the link's work, on virtual threads in production
     * @param channel the SSDP socket
     * @param addresses the address check, whose own address the link sets
     * @param policy which speaker addresses and ports are accepted ({@code addresses.policy()} in production)
     * @return the link
     */
    public static SonosLink create(LinkSettings settings, Clock clock, Scheduler scheduler, Executor executor,
                                   SsdpChannel channel, SpeakerAddresses addresses, SpeakerEndpointPolicy policy) {
        return new SonosLink(settings, clock, scheduler, executor, channel, addresses, policy);
    }

    /**
     * The transport the service uses.
     *
     * @return the transport
     */
    public LinkedTransport transport() {
        return core.transport;
    }

    /** Tells the listeners the household changed (package-private so a test can overflow the hub's queue). */
    void householdChanged() {
        core.hub.householdChanged();
    }

    /** Chooses the local address, starts the listener (if eventing can work), schedules the probe, and looks. */
    public void start() {
        LinkTimings timings = settings.timings();
        eventing.start();
        handles.add(scheduler.scheduleAtFixedRate(() -> executor.execute(this::tick), timings.probePeriod(),
            timings.probePeriod()));
        handles.add(scheduler.scheduleAtFixedRate(() -> executor.execute(recovery::reconcile),
            timings.reconcilePeriod(), timings.reconcilePeriod()));
        bootstrap.kick();
    }

    /**
     * Step 1 of shutdown: the link's own periodic work stops (the probe, the reconciliation and the reads it has
     * spread over its period, rediscovery and the sweep of expired subscriptions). Subscription timers run on until
     * {@link #unsubscribeAll()} closes the subscriptions.
     */
    public void stopScheduling() {
        stopped = true;
        bootstrap.stop();
        recovery.stop();
        handles.forEach(ScheduledHandle::cancel);
        handles.clear();
    }

    /** Step 3 of shutdown: unsubscribes every SID within the shutdown budget, and starts nothing new. */
    public void unsubscribeAll() {
        eventing.unsubscribeAll();
    }

    /** Step 4 of shutdown: stops the NOTIFY listener. */
    public void stopListener() {
        eventing.stopListener();
    }

    @Override
    public void close() {
        stopScheduling();
        unsubscribeAll();
        stopListener();
        eventing.close();
        core.speaker.close();
    }

    /**
     * The link's liveness: the scheduler has ticked recently.
     *
     * @return the result
     */
    public Liveness linkLiveness() {
        return liveness.check();
    }

    /**
     * The listener's liveness; healthy while eventing is off, since there is no listener then.
     *
     * @return the result
     */
    public Liveness listenerLiveness() {
        return eventing.listenerLiveness();
    }

    /**
     * The port the NOTIFY listener is bound to.
     *
     * @return the port
     */
    public int eventPort() {
        return eventing.port();
    }

    private void tick() {
        if (stopped) {
            return;
        }
        liveness.tick();
        eventing.subscriptions().sweep();
        if (core.health.counts().online() == 0) {
            bootstrap.kick();
        }
        recovery.probe();
    }

    private void probeNew(PlayerId player) {
        core.transport.transportInfo(player, clock.instant().plus(settings.timings().probeTimeout()));
    }

    private HouseholdStatus householdStatus() {
        int found = core.cache.current().map(topology -> topology.players().size()).orElse(0);
        return household.status(found, eventing.silent(), eventing.off());
    }

    private DeviceStatus deviceStatus() {
        PlayerHealth.Counts counts = core.health.counts();
        return new DeviceStatus(counts.players(), counts.online(), counts.apiDisabled(),
            eventing.subscriptions().activeCount(), eventing.silent());
    }
}
