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

    private final AtomicLong readSeq = new AtomicLong();
    private final Map<PlayerId, InetSocketAddress> bootstrap = new ConcurrentHashMap<>();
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
            bootstrap.clear();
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
     * Remembers a speaker discovery found, so a first read can be addressed to it before any topology names it.
     *
     * @param id the player
     * @param address where it is
     */
    void bootstrap(PlayerId id, InetSocketAddress address) {
        bootstrap.put(id, address);
    }

    /**
     * Where a player is: the address discovery just confirmed if there is one (it is newer than any topology, which
     * may name an address the speaker has since left), else the published topology's. A publication clears the
     * confirmed addresses, so the topology it carries is used from then on.
     */
    @Override
    public Optional<InetSocketAddress> addressOf(PlayerId player) {
        InetSocketAddress confirmed = bootstrap.get(player);
        if (confirmed != null) {
            return Optional.of(confirmed);
        }
        Topology topology = current;
        return topology == null ? Optional.empty() : topology.player(player).map(Player::address);
    }
}
