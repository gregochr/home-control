package org.gregochr.home.sonos.upnp.link;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import org.gregochr.home.platform.core.state.Known;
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
    private final Scheduler scheduler;
    private final Executor executor;
    private final LinkCore core;
    private final HouseholdState household = new HouseholdState();
    private final LinkLiveness liveness;
    private final Eventing eventing;
    private final Bootstrap bootstrap;
    private final Recovery recovery;
    private final LinkReactions reactions;
    private final List<ScheduledHandle> handles = new CopyOnWriteArrayList<>();
    private volatile boolean stopped;

    private SonosLink(LinkSettings settings, LinkClocks clocks, Scheduler scheduler, Executor executor,
                      SsdpChannel channel, SpeakerAddresses addresses, SpeakerEndpointPolicy policy) {
        this.settings = settings;
        this.scheduler = scheduler;
        this.executor = executor;
        LinkTimings timings = settings.timings();
        this.core = new LinkCore(settings, clocks, scheduler, executor, policy, this::householdStatus,
            this::deviceStatus);
        this.eventing = new Eventing(settings, clocks, scheduler, executor, addresses, core.health, core.cache,
            core.hub, core.reads::request, core.applied, core.told, core.sources);
        this.reactions = LinkReactions.over(core, eventing.subscriptions(), this::probeNew, clocks.ticker(), scheduler,
            executor);
        core.hub.add(reactions);
        this.liveness = new LinkLiveness(clocks.ticker(), timings.livenessWindow());
        HouseholdFinder finder = Finders.of(settings, clocks, channel, core.calls, policy, addresses,
            core.health::signOfLife);
        this.bootstrap = new Bootstrap(finder, household, settings.householdPin(), core.cache,
            core.transport::readTopology, scheduler, executor, clocks.ticker(), timings, core.hub::householdChanged);
        this.recovery = new Recovery(core.transport, core.cache, core.health, core.anchors, core.told,
            core.reads::request, executor, scheduler, clocks, timings);
        core.hub.onOverflow(core::lostAll, recovery::onOverflow);
    }

    /**
     * Builds the link. Nothing runs until {@link #start()}.
     *
     * @param settings the configuration
     * @param clocks the wall clock and the monotonic ticker every deadline is measured on
     * @param scheduler runs the delayed and repeating work (each task only hands off to the executor)
     * @param executor runs the link's work, on virtual threads in production. It must never run a task on the
     *                 caller's thread, also not one it refuses: the link and its listeners submit work while holding
     *                 their locks, and a task run there takes other locks under them, which can deadlock
     * @param channel the SSDP socket
     * @param addresses the address check, whose own address the link sets
     * @param policy which speaker addresses and ports are accepted ({@code addresses.policy()} in production)
     * @return the link
     */
    public static SonosLink create(LinkSettings settings, LinkClocks clocks, Scheduler scheduler, Executor executor,
                                   SsdpChannel channel, SpeakerAddresses addresses, SpeakerEndpointPolicy policy) {
        return new SonosLink(settings, clocks, scheduler, executor, channel, addresses, policy);
    }

    /**
     * The transport the service uses.
     *
     * @return the transport
     */
    public LinkedTransport transport() {
        return core.transport;
    }

    /**
     * Told what became of one read of the favourites list: one that failed while a change would be heard is made
     * again.
     *
     * @param answered whether the list was read
     */
    public void favouritesRead(boolean answered) {
        core.favouritesRead(answered);
    }

    /**
     * Whether a change of the favourites would be heard now, as a browse of them asks when it begins and when it ends.
     * A no counts the list lost if it was heard, so that one read of it is asked for.
     *
     * @return true with a live subscription, and always with eventing off
     */
    public boolean browsedUnderALiveSubscription() {
        return core.browsedUnderALiveSubscription();
    }

    /**
     * How often the favourites have been counted lost, told to the listeners or not. It never blocks.
     *
     * @return the count
     */
    public long favouritesLosses() {
        return core.sources.favouritesLosses();
    }

    /**
     * Takes a browse of the favourites as heard through, unless they have been counted lost since it began.
     *
     * @param since {@link #favouritesLosses()} as it was when the browse began
     * @return whether its list may be stood by
     */
    public boolean favouritesHeard(long since) {
        return core.sources.favouritesHeard(since);
    }

    /** Tells the listeners the household changed (package-private so a test can overflow the hub's queue). */
    void householdChanged() {
        core.hub.householdChanged();
    }

    /**
     * Whether discovery is between attempts: none is queued or running, so no discovery round is under way and none
     * can start until a later kick or a retry that has come due. Once the link's scheduling has stopped none starts at
     * all. A test waits for this where it would otherwise leave a round running into the next test.
     *
     * @return true if no discovery attempt is queued or running
     */
    public boolean discoveryIdle() {
        return bootstrap.idle();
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
        reactions.stop();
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

    /** Whether the listener has handed over every event it has answered. */
    boolean listenerIdle() {
        return eventing.listenerIdle();
    }

    private void tick() {
        if (stopped) {
            return;
        }
        liveness.tick();
        eventing.subscriptions().sweep();
        core.askForWhatIsLeft();
        if (core.health.counts().online() == 0) {
            bootstrap.kick();
        }
        recovery.probe();
    }

    private void probeNew(PlayerId player) {
        recovery.probeNew(player);
    }

    private HouseholdStatus householdStatus() {
        int found = core.cache.current().map(topology -> topology.players().size()).orElse(0);
        // with no subscription and nothing silent, whether events arrive is not yet known
        Known<Boolean> silence = Known.of(eventing.silent())
            .onlyIf(eventing.silent() || eventing.subscriptions().activeCount() > 0);
        return household.status(found, silence, eventing.off());
    }

    private DeviceStatus deviceStatus() {
        PlayerHealth.Counts counts = core.health.counts();
        return new DeviceStatus(counts.players(), counts.online(), counts.apiDisabled(),
            eventing.subscriptions().activeCount(), eventing.silent());
    }
}
