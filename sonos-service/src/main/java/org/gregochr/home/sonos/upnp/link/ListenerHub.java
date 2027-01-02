package org.gregochr.home.sonos.upnp.link;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.gregochr.home.sonos.device.DeviceListener;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Losses;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.Topology;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Fans each change out to every {@link DeviceListener}. It only queues: each call is handed to a
 * {@link SerialExecutor} on the link's threads, so the thread that made the change (a command holding a lock, the
 * NOTIFY listener) never runs a listener's work, and listeners hear changes in the order they happened. A listener
 * that throws is logged by class, and the others still run. The queue holds at most {@value #QUEUE_CAPACITY} calls;
 * when it is full a call is dropped and the resynchronisation action (an immediate full read of every service,
 * favourites included, through the ordinary path) runs, once at a time, so the listeners that missed a change hear
 * of the state again. How often that action may run is its own business: the link spaces the runs out
 * ({@link ResyncThrottle}).
 *
 * <p>A loss is never queued. It is a flag, one for each source, set again and again without harm, and all that are set
 * are told together before the next queued call: so whatever was queued after a loss is heard after it, a thousand
 * drops cost the listeners one telling, and the telling of a loss can never fill the queue (ADR-0045). So a loss can
 * overtake what was queued before it: what restores a source, and what an event said, are queued with a check that it
 * has not been lost since, and are told as old words if it has. From the moment a loss is flagged until every listener
 * has returned from being told of it, the source is {@link #untold}: a read may have made up for it already, and a
 * report made meanwhile still stands by nothing of it.
 */
final class ListenerHub implements DeviceListener {

    private static final Logger LOG = LoggerFactory.getLogger(ListenerHub.class);

    static final int QUEUE_CAPACITY = 1024;

    private final List<DeviceListener> listeners = new CopyOnWriteArrayList<>();
    private final SerialExecutor queue;
    private final Executor backing;
    private final AtomicBoolean resyncing = new AtomicBoolean();
    private volatile Runnable resync = () -> { };
    private volatile Runnable dropped = () -> { };
    /** Guards the flags below. */
    private final Object flags = new Object();
    private final Set<Losses.Source> lostPlayers = new LinkedHashSet<>();
    private boolean lostTopology;
    private boolean lostFavourites;
    /** What is flagged and not yet taken in by every listener; changed under the flags' lock, read under none. */
    private final Set<Object> untold = ConcurrentHashMap.newKeySet();

    ListenerHub(Executor backing) {
        this(backing, QUEUE_CAPACITY);
    }

    ListenerHub(Executor backing, int capacity) {
        this.backing = backing;
        this.queue = new SerialExecutor(backing, capacity, this::overflowed);
    }

    /**
     * Sets what a dropped call leads to: at once what marks everything as lost, which must queue nothing here, and
     * then what recovers the listeners.
     */
    void onOverflow(Runnable losses, Runnable recovery) {
        this.dropped = losses;
        this.resync = recovery;
    }

    private void overflowed() {
        dropped.run();
        if (resyncing.compareAndSet(false, true)) {
            backing.execute(() -> {
                resyncing.set(false);
                resync.run();
            });
        }
    }

    void add(DeviceListener listener) {
        listeners.add(listener);
    }

    @Override
    public void topologyChanged(Topology topology) {
        dispatch(listener -> listener.topologyChanged(topology));
    }

    @Override
    public void playerReport(PlayerId player, PlayerReport report) {
        playerReport(player, report, () -> true);
    }

    /**
     * What a player said, told as old words if anything of the source has been lost from the report's arrival to its
     * telling, which {@code unbroken} answers.
     */
    void playerReport(PlayerId player, PlayerReport report, BooleanSupplier unbroken) {
        queue.execute(() -> {
            if (unbroken.getAsBoolean()) {
                tell(listener -> listener.playerReport(player, report));
            } else {
                tell(listener -> listener.oldPlayerReport(player, report));
            }
        });
    }

    @Override
    public void favouritesChanged() {
        dispatch(DeviceListener::favouritesChanged);
    }

    @Override
    public void sourceLost(PlayerId player, EventService service) {
        lost(new Losses(Set.of(new Losses.Source(player, service)), false, false));
    }

    @Override
    public void playerRead(PlayerId player, EventService service, PlayerReport report) {
        playerRead(player, service, report, () -> true);
    }

    /** A whole word of a source: told as old words if the source has been lost again before it is heard. */
    void playerRead(PlayerId player, EventService service, PlayerReport report, BooleanSupplier unbroken) {
        queue.execute(() -> {
            if (unbroken.getAsBoolean()) {
                tell(listener -> listener.playerRead(player, service, report));
            } else {
                tell(listener -> listener.oldPlayerReport(player, report));
            }
        });
    }

    @Override
    public void topologyLost(long readSeq) {
        lost(new Losses(Set.of(), true, false));
    }

    /** The topology counts again from this read number, unless it has been lost again before this is heard. */
    void topologyHeard(long readSeq, BooleanSupplier unbroken) {
        queue.execute(() -> {
            if (unbroken.getAsBoolean()) {
                tell(listener -> listener.topologyLost(readSeq));
            }
        });
    }

    @Override
    public void favouritesLost() {
        lost(new Losses(Set.of(), false, true));
    }

    @Override
    public void lost(Losses losses) {
        synchronized (flags) {
            lostPlayers.addAll(losses.players());
            lostTopology |= losses.topology();
            lostFavourites |= losses.favourites();
            untold.addAll(sources(losses));
        }
        queue.first(this::tellLosses);
    }

    private void tellLosses() {
        Losses losses;
        synchronized (flags) {
            losses = new Losses(new LinkedHashSet<>(lostPlayers), lostTopology, lostFavourites);
            lostPlayers.clear();
            lostTopology = false;
            lostFavourites = false;
        }
        // asked for again while the one before was still taking the flags
        if (!losses.players().isEmpty() || losses.topology() || losses.favourites()) {
            tell(listener -> listener.lost(losses));
            takenIn(losses);
            tell(DeviceListener::lossesTakenIn);
        }
    }

    /** The listeners have these: what has been lost again meanwhile is still to be told. */
    private void takenIn(Losses told) {
        synchronized (flags) {
            Set<Object> done = sources(told);
            done.removeAll(sources(new Losses(lostPlayers, lostTopology, lostFavourites)));
            untold.removeAll(done);
        }
    }

    /** The sources that losses are of, each as {@link Sources} names it. */
    private static Set<Object> sources(Losses losses) {
        Set<Object> named = new HashSet<>();
        losses.players().forEach(lost -> named.add(new LinkKey(lost.player(), lost.service())));
        if (losses.topology()) {
            named.add(EventService.ZONE_GROUP_TOPOLOGY);
        }
        if (losses.favourites()) {
            named.add(EventService.CONTENT_DIRECTORY);
        }
        return named;
    }

    /** Has the listeners report what they hold: what has not changed is not published again. */
    void reportAgain() {
        dispatch(DeviceListener::lossesTakenIn);
    }

    /** Whether a loss of this source is flagged and not yet taken in. It takes no lock. */
    boolean untold(Object source) {
        return untold.contains(source);
    }

    @Override
    public void statusChanged(PlayerId player) {
        dispatch(listener -> listener.statusChanged(player));
    }

    @Override
    public void householdChanged() {
        dispatch(DeviceListener::householdChanged);
    }

    private void dispatch(Consumer<DeviceListener> call) {
        queue.execute(() -> tell(call));
    }

    private void tell(Consumer<DeviceListener> call) {
        for (DeviceListener listener : listeners) {
            try {
                call.accept(listener);
            } catch (RuntimeException e) {
                LOG.warn("A device listener threw {}", e.getClass().getSimpleName());
            }
        }
    }
}
