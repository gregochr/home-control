package org.gregochr.home.sonos.upnp.link;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.TransportState;

/**
 * What recovers lost NOTIFYs (PLAN 5.7). The probe asks every visible player for its transport state, volume and
 * mute (each with its own deadline, in parallel); the results feed player health, and a coordinator's transport
 * state or any player's volume or mute that differs from what the listeners were last told requests a full read of
 * that service.
 * Reconciliation re-reads the topology, every coordinator's AVTransport and every visible player's RenderingControl,
 * each request scheduled at an even share of the period so the speakers see no burst; the reads go through the
 * coalescer and are ordinary full reads.
 */
final class Recovery {

    private static final int RESYNC_DIVISOR = 60;

    private final AtomicBoolean probing = new AtomicBoolean();
    private volatile boolean stopped;

    /** What one player answered to the probe; a field is null if its call failed. */
    private record Probed(PlayerId player, TransportState transport, Integer volume, Boolean muted) {
    }

    private final LinkedTransport transport;
    private final TopologyCache cache;
    private final PlayerHealth health;
    private final Anchors anchors;
    private final LastTold told;
    private final Consumer<LinkKey> request;
    private final Executor executor;
    private final Scheduler scheduler;
    private final LongSupplier ticker;
    private final LinkTimings timings;
    private final ResyncThrottle throttle;

    Recovery(LinkedTransport transport, TopologyCache cache, PlayerHealth health, Anchors anchors, LastTold told,
             Consumer<LinkKey> request, Executor executor, Scheduler scheduler, LinkClocks clocks,
             LinkTimings timings) {
        this.transport = transport;
        this.cache = cache;
        this.health = health;
        this.anchors = anchors;
        this.told = told;
        this.request = request;
        this.executor = executor;
        this.scheduler = scheduler;
        this.ticker = clocks.ticker();
        this.timings = timings;
        this.throttle = new ResyncThrottle(clocks.ticker(), scheduler, executor,
            timings.reconcilePeriod().dividedBy(RESYNC_DIVISOR), this::resync);
    }

    /**
     * A listener queue overflowed. A resynchronisation's own reads can overflow a stuck queue again, so they are
     * spaced out: at most one per sixtieth of the reconciliation period (5 s in production), and one trailing one
     * if more overflows come inside that window.
     */
    void onOverflow() {
        throttle.request();
    }

    /** Ends the work: no probe starts and no scheduled reconciliation read is requested after this. */
    void stop() {
        stopped = true;
    }

    /** Probes every visible player once and compares the answers with what the listeners were told. */
    void probe() {
        if (stopped || !probing.compareAndSet(false, true)) {
            return;
        }
        try {
            probeAll();
        } finally {
            probing.set(false);
        }
    }

    private void probeAll() {
        Topology topology = cache.current().orElse(null);
        if (topology == null) {
            return;
        }
        Set<PlayerId> coordinators = topology.groups().stream().map(Group::coordinator).filter(Objects::nonNull)
            .collect(Collectors.toSet());
        List<CompletableFuture<Probed>> probes = topology.players().stream()
            .map(player -> CompletableFuture.supplyAsync(() -> probeOne(player.id()), executor)).toList();
        for (CompletableFuture<Probed> probe : probes) {
            Probed probed = probe.join();
            if (coordinators.contains(probed.player()) && probed.transport() != null
                && probed.transport() != told.transport(probed.player())) {
                request.accept(new LinkKey(probed.player(), EventService.AV_TRANSPORT));
            }
            if (renderingDiffers(probed)) {
                request.accept(new LinkKey(probed.player(), EventService.RENDERING_CONTROL));
            }
        }
    }

    /** Whether the probed volume or mute differs from what the listeners were told; an unanswered call never does. */
    private boolean renderingDiffers(Probed probed) {
        return differs(probed.volume(), told.volume(probed.player()))
            || differs(probed.muted(), told.muted(probed.player()));
    }

    private static boolean differs(Object probed, Object last) {
        return probed != null && !probed.equals(last);
    }

    /** Asks a player that has just appeared for its transport state, so its health is known at once. */
    void probeNew(PlayerId player) {
        transport.transportInfo(player, deadline());
    }

    /**
     * Asks for the transport state, the volume and the mute in parallel, each call with its own deadline. The
     * probe's deadline is taken before the client's own, so a probe that gets no answer never looks to the client
     * like it ran its full own deadline; it is the probe's budget that ran out, and that is the probe's to count:
     * when nothing came back at all and a call timed out, the player is told a timeout once (the second in a row
     * marks it offline).
     */
    private Probed probeOne(PlayerId player) {
        CompletableFuture<CallResult<TransportState>> state = CompletableFuture.supplyAsync(
            () -> transport.transportInfo(player, deadline()), executor);
        CompletableFuture<CallResult<Integer>> volume = CompletableFuture.supplyAsync(
            () -> transport.volume(player, deadline()), executor);
        CompletableFuture<CallResult<Boolean>> mute = CompletableFuture.supplyAsync(
            () -> transport.mute(player, deadline()), executor);
        CallResult<TransportState> stateResult = state.join();
        CallResult<Integer> volumeResult = volume.join();
        CallResult<Boolean> muteResult = mute.join();
        boolean timedOut = budgetRanOut(stateResult) || budgetRanOut(volumeResult) || budgetRanOut(muteResult);
        boolean answered = stateResult instanceof CallResult.Ok || volumeResult instanceof CallResult.Ok
            || muteResult instanceof CallResult.Ok;
        if (timedOut && !answered) {
            health.timedOut(player);
        }
        return new Probed(player, stateResult instanceof CallResult.Ok<TransportState> ok ? ok.value() : null,
            volumeResult instanceof CallResult.Ok<Integer> ok ? ok.value() : null,
            muteResult instanceof CallResult.Ok<Boolean> ok ? ok.value() : null);
    }

    /** A timeout the client took for the probe's deadline, which health did not count; its own deadline it did. */
    private static boolean budgetRanOut(CallResult<?> result) {
        return result instanceof CallResult.TimedOut<?> timedOut && !timedOut.ownDeadline();
    }

    private Deadline deadline() {
        return Deadline.after(ticker, timings.probeTimeout());
    }

    private void requestUnlessStopped(LinkKey key) {
        if (!stopped) {
            request.accept(key);
        }
    }

    /** Schedules one reconciliation sweep, spread evenly over the reconciliation period. */
    void reconcile() {
        Topology topology = cache.current().orElse(null);
        if (stopped || topology == null) {
            return;
        }
        List<LinkKey> keys = sweepKeys(topology, false);
        for (int i = 0; i < keys.size(); i++) {
            LinkKey key = keys.get(i);
            Duration delay = timings.reconcilePeriod().multipliedBy(i).dividedBy(keys.size());
            scheduler.schedule(() -> {
                if (!stopped) {
                    executor.execute(() -> requestUnlessStopped(key));
                }
            }, delay);
        }
    }

    /**
     * Requests, at once, a full read of everything a listener may have missed: the topology and the favourites
     * (ContentDirectory) on the anchor, every coordinator's AVTransport and every visible player's RenderingControl.
     * It is for a listener queue that overflowed, where waiting for the next spread sweep would leave the listeners
     * stale for a whole reconciliation period. The reads go through the coalescer, so a repeat costs at most one
     * more read per key.
     */
    void resync() {
        Topology topology = cache.current().orElse(null);
        if (stopped || topology == null) {
            return;
        }
        sweepKeys(topology, true).forEach(request);
    }

    private List<LinkKey> sweepKeys(Topology topology, boolean withFavourites) {
        List<LinkKey> keys = new ArrayList<>();
        anchors.peek(topology, health::usable).ifPresent(anchor -> {
            keys.add(new LinkKey(anchor.id(), EventService.ZONE_GROUP_TOPOLOGY));
            if (withFavourites) {
                keys.add(new LinkKey(anchor.id(), EventService.CONTENT_DIRECTORY));
            }
        });
        topology.groups().stream().map(Group::coordinator).filter(Objects::nonNull)
            .forEach(id -> keys.add(new LinkKey(id, EventService.AV_TRANSPORT)));
        topology.players().stream().map(Player::id)
            .forEach(id -> keys.add(new LinkKey(id, EventService.RENDERING_CONTROL)));
        return keys;
    }
}
