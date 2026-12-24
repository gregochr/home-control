package org.gregochr.home.sonos.command;

import java.net.InetAddress;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;

import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.NonRoom;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.Topology;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One room that may be started again: the speaker that was the room has become a hidden member of the pair's first
 * speaker (docs/STEP-11.md 11.2). It ends once, for good.
 */
final class RejoinClaim implements Rejoin {

    /** The longest after the connection ended that the room may still be started. */
    static final Duration TOO_LATE = Duration.ofSeconds(60);

    private static final Logger LOG = LoggerFactory.getLogger(RejoinClaim.class);

    /** What the pair looks like now; a change of any of it restarts the wait for it to settle. */
    record Shape(PlayerId coordinator, Set<PlayerId> members, Set<PlayerId> hidden) {

        static Shape of(Topology topology, PlayerId coordinator) {
            Group group = topology.groupOf(coordinator).orElse(new Group(null, List.of()));
            Set<PlayerId> hidden = topology.nonRooms().stream()
                .filter(other -> other.kind() == NonRoom.Kind.INVISIBLE && coordinator.equals(other.coordinator()))
                .map(NonRoom::id).collect(Collectors.toSet());
            return new Shape(group.coordinator(), Set.copyOf(group.members()), hidden);
        }

        /** Whether the old speaker is a hidden member of the new one, which leads a group with no other room. */
        boolean pairs(PlayerId old, PlayerId now) {
            return now.equals(coordinator) && members.equals(Set.of(now)) && hidden.contains(old);
        }
    }

    /** What the claim is made of, fixed when the pair re-formed. */
    record Origin(PlayerId old, PlayerId now, RejoinSample sample, long playNumber, InetAddress address, int volume,
                  long reformed) {

        @Override
        public String toString() {
            return "Origin[redacted]";
        }
    }

    /** What the claim is checked against while it lasts. */
    record World(SonosTransport transport, CommandCounts counts, BooleanSupplier closed, LongSupplier ticker) {
    }

    private final Origin origin;
    private final World world;
    private final AtomicBoolean over = new AtomicBoolean();
    private volatile Shape shape;
    private volatile long settledSince;
    /** When the old speaker's connection to the relay ended, once that has been found; else null. */
    volatile Long ended;
    /** Whether a restart has been queued, so that it counts towards the limit. */
    volatile boolean counted;
    final AtomicInteger tries = new AtomicInteger();
    /** No restart is queued before this ticker reading. */
    volatile long notBefore;

    RejoinClaim(Origin origin, World world, Shape shape) {
        this.origin = origin;
        this.world = world;
        this.shape = shape;
        this.settledSince = origin.reformed();
        this.notBefore = origin.reformed();
    }

    Origin origin() {
        return origin;
    }

    /** A new topology was published; true if it changes the pair, so that the wait for it to settle starts again. */
    boolean observe(Shape now) {
        if (now.equals(shape)) {
            return false;
        }
        shape = now;
        settledSince = world.ticker().getAsLong();
        return true;
    }

    /** Whether the pair has been the same for this long. */
    boolean settled(Duration length) {
        return world.ticker().getAsLong() - settledSince >= length.toNanos();
    }

    boolean over() {
        return over.get();
    }

    /** Ends the claim for good; the first reason is the one logged. */
    void refuse(String reason) {
        if (over.compareAndSet(false, true)) {
            LOG.info("A speaker rejoined its pair; its room is not started again room={} reason={}",
                origin.sample().room().value(), reason);
        }
    }

    /** Ends the claim because the room has been started. */
    void spend() {
        over.set(true);
    }

    /** Why the claim can no longer be met, or null. Nothing here waits. */
    String broken() {
        if (world.closed().getAsBoolean()) {
            return "shutting-down";
        }
        if (!world.counts().nothingSince(List.of(origin.old(), origin.now()), origin.playNumber())) {
            return "commanded";
        }
        if (!world.transport().topology().map(topology -> Shape.of(topology, origin.now()))
                .filter(found -> found.pairs(origin.old(), origin.now())).isPresent()) {
            return "regrouped";
        }
        Long at = ended;
        return at != null && world.ticker().getAsLong() - at > TOO_LATE.toNanos() ? "too-late" : null;
    }

    @Override
    public boolean holds() {
        return !over() && broken() == null;
    }

    @Override
    public int volume() {
        return origin.volume();
    }
}
