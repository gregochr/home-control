package org.gregochr.home.sonos.upnp.link;

import java.net.InetSocketAddress;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.upnp.PlayerLocator;

/**
 * The last published topology (STEP-4, "The topology cache"). Every read takes a number when its request starts, and
 * {@link #offer} publishes a read only if it is newer than the one held, so a slow background read can never
 * overwrite a command's newer synchronous re-read. Readers get an immutable {@link Topology} from a volatile field
 * and never lock. It is also the {@link PlayerLocator}: the published topology first, then the speakers discovery
 * has found but no topology yet names.
 *
 * <p>The publisher is told once per publication, in order, on the thread that published. It must only enqueue the
 * work.
 */
final class TopologyCache implements PlayerLocator {

    /** An address discovery confirmed, and the number of the read it was confirmed for. */
    private record Confirmed(InetSocketAddress address, long readSeq) {
    }

    private final AtomicLong readSeq = new AtomicLong();
    private final Map<PlayerId, Confirmed> bootstrap = new ConcurrentHashMap<>();
    private final Consumer<Topology> published;
    private volatile Topology current;

    TopologyCache(Consumer<Topology> published) {
        this.published = published;
    }

    /**
     * Numbers a read. Call it when the request starts.
     *
     * @return the read's number, greater than every number given before
     */
    long startRead() {
        return readSeq.incrementAndGet();
    }

    /**
     * Publishes a read if it is newer than the one held.
     *
     * @param topology the read, carrying the number {@link #startRead()} gave it
     * @return true if it was published
     */
    boolean offer(Topology topology) {
        synchronized (this) {
            if (current != null && topology.readSeq() <= current.readSeq()) {
                return false;
            }
            current = topology;
            // Under the lock, so the publications are told in the order they were made. The publisher only
            // enqueues, so this never runs a listener's work while holding it.
            published.accept(topology);
        }
        return true;
    }

    /**
     * The last published topology.
     *
     * @return the topology, or empty before the first read
     */
    Optional<Topology> current() {
        return Optional.ofNullable(current);
    }

    /**
     * Remembers a speaker discovery found, so a first read can be addressed to it before any topology names it. The
     * address is tagged with the number of the read made to it ({@link #startRead()}, passed to that read), and
     * serves only while the published topology is older than that read: the read's own publication, or any later
     * one, outranks it. One that is no newer than the topology held is not kept at all.
     *
     * @param id the player
     * @param address where it is
     * @param readSeq the number the read of this address was given
     */
    void bootstrap(PlayerId id, InetSocketAddress address, long readSeq) {
        synchronized (this) {
            Topology held = current;
            if (held == null || readSeq > held.readSeq()) {
                bootstrap.put(id, new Confirmed(address, readSeq));
            }
        }
    }

    /**
     * Forgets the address a read was confirmed for, once the read is over, whether it failed (the address must not
     * keep overriding the topology's) or published (the topology outranks it already). An address confirmed for a
     * newer read stays.
     *
     * @param id the player
     * @param readSeq the number the read was given
     */
    void forget(PlayerId id, long readSeq) {
        synchronized (this) {
            Confirmed held = bootstrap.get(id);
            if (held != null && held.readSeq() == readSeq) {
                bootstrap.remove(id);
            }
        }
    }

    /**
     * Where a player is: the address discovery just confirmed if a read for it is newer than the published topology
     * (the address is newer than that topology, which may name one the speaker has since left), else the published
     * topology's. A topology published by that read, or any later one, outranks the confirmed address.
     */
    @Override
    public Optional<InetSocketAddress> addressOf(PlayerId player) {
        // The confirmation first, then the topology: a publication between the two can only make the confirmation
        // older than the topology, never the other way, so the pair is never torn.
        Confirmed confirmed = bootstrap.get(player);
        Topology topology = current;
        if (confirmed != null && (topology == null || confirmed.readSeq() > topology.readSeq())) {
            return Optional.of(confirmed.address());
        }
        return topology == null ? Optional.empty() : topology.player(player).map(Player::address);
    }

    /** How many confirmed addresses are kept, served or not (a test seam). */
    int confirmedCount() {
        return bootstrap.size();
    }
}
