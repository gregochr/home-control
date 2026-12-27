package org.gregochr.home.sonos.upnp.link;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;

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
 * What recovers lost NOTIFYs (PLAN 5.7), and what a check of a player is. A check asks a player for its transport
 * state, volume and mute (each with its own deadline, in parallel); the results feed player health, and a
 * coordinator's transport state or any player's volume or mute that differs from what the listeners were last told
 * requests a full read of that service. The probe checks every visible player once a period; {@link SpeakerChecks}
 * says when a player is checked besides.
 * Reconciliation re-reads the topology, every coordinator's AVTransport and every visible player's RenderingControl,
 * each request scheduled at an even share of the period so the speakers see no burst; the reads go through the
 * coalescer and are ordinary full reads.
 */
final class Recovery {

    private static final int RESYNC_DIVISOR = 60;

    private final AtomicBoolean probing = new AtomicBoolean();
    private volatile boolean stopped;

    /** What a check found that its caller needs: whether a call could not reach the player. */
    record Checked(boolean unreachable) {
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
    private final SpeakerChecks<Checked> checks;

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
        this.checks = new SpeakerChecks<>(clocks.ticker(), scheduler, executor, health::tracks, this::check);
        health.watch(checks);
    }

    /**
     * A listener queue overflowed. A resynchronisation's own reads can overflow a stuck queue again, so they are
     * spaced out: at most one per sixtieth of the reconciliation period (5 s in production), and one trailing one
     * if more overflows come inside that window.
     */
    void onOverflow() {
        throttle.request();
    }

    /** Ends the work: no check starts and no scheduled reconciliation read is requested after this. */
    void stop() {
        stopped = true;
        checks.stop();
    }

    /** Checks every visible player once; if one cannot be reached, the topology is read again. */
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
        List<CompletableFuture<Checked>> probes = topology.players().stream()
            .map(player -> checks.periodic(player.id())).toList();
        boolean unreachable = false;
        for (CompletableFuture<Checked> probe : probes) {
            Checked checked = probe.join();
            unreachable |= checked != null && checked.unreachable();
        }
        if (unreachable) {
            transport.readTopologyAgain();
        }
    }

    /** Checks a player that has just appeared, so its health is known at once, and often for a while. */
    void probeNew(PlayerId player) {
        checks.appeared(player);
    }

    /**
     * Makes one check of a player: its transport state, volume and mute, in parallel. An answer counts as soon as it
     * arrives. A timeout is not noted call by call: the check is silent if a call timed out and none was answered,
     * which is told to health once, with the mark from when the check started. It asks for no topology read of its
     * own unless it marks the player offline.
     */
    private Checked check(PlayerId player) {
        PlayerHealth.Mark mark = health.mark(player);
        CompletableFuture<CallResult<TransportState>> state = ask(player, mark,
            deadline -> transport.calls.transportInfo(player, deadline));
        CompletableFuture<CallResult<Integer>> volume = ask(player, mark,
            deadline -> transport.calls.volume(player, deadline));
        CompletableFuture<CallResult<Boolean>> mute = ask(player, mark,
            deadline -> transport.calls.mute(player, deadline));
        List<CallResult<?>> results = List.of(state.join(), volume.join(), mute.join());
        compare(player, value(state.join()), value(volume.join()), value(mute.join()));
        boolean timedOut = results.stream().anyMatch(CallResult.TimedOut.class::isInstance);
        boolean answered = results.stream().anyMatch(Recovery::answered);
        if (timedOut && !answered && health.silent(player, mark)) {
            transport.readTopologyAgain();
        }
        return new Checked(results.stream().anyMatch(CallResult.Unreachable.class::isInstance));
    }

    /** One call of a check, on the executor, its answer noted as soon as it arrives. */
    private <T> CompletableFuture<CallResult<T>> ask(PlayerId player, PlayerHealth.Mark mark,
                                                     Function<Deadline, CallResult<T>> call) {
        return CompletableFuture.supplyAsync(() -> {
            CallResult<T> result = call.apply(deadline());
            if (!(result instanceof CallResult.TimedOut)) {
                health.record(player, mark, result);
            }
            return result;
        }, executor);
    }

    /** Requests a full read of each service whose answer differs from what the listeners were last told. */
    private void compare(PlayerId player, TransportState state, Integer volume, Boolean muted) {
        boolean coordinator = cache.current().stream().flatMap(topology -> topology.groups().stream())
            .anyMatch(group -> player.equals(group.coordinator()));
        if (coordinator && state != null && state != told.transport(player)) {
            requestUnlessStopped(new LinkKey(player, EventService.AV_TRANSPORT));
        }
        if (differs(volume, told.volume(player)) || differs(muted, told.muted(player))) {
            requestUnlessStopped(new LinkKey(player, EventService.RENDERING_CONTROL));
        }
    }

    private static <T> T value(CallResult<T> result) {
        return result instanceof CallResult.Ok<T> ok ? ok.value() : null;
    }

    private static boolean answered(CallResult<?> result) {
        return !(result instanceof CallResult.TimedOut || result instanceof CallResult.Unreachable);
    }

    private static boolean differs(Object probed, Object last) {
        return probed != null && !probed.equals(last);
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
