package org.gregochr.home.sonos.upnp.link;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.gregochr.home.sonos.device.DeviceListener;
import org.gregochr.home.sonos.device.EventService;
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
 */
final class ListenerHub implements DeviceListener {

    private static final Logger LOG = LoggerFactory.getLogger(ListenerHub.class);

    static final int QUEUE_CAPACITY = 1024;

    private final List<DeviceListener> listeners = new CopyOnWriteArrayList<>();
    private final SerialExecutor queue;
    private final Executor backing;
    private final AtomicBoolean resyncing = new AtomicBoolean();
    private volatile Runnable resync = () -> { };

    ListenerHub(Executor backing) {
        this(backing, QUEUE_CAPACITY);
    }

    ListenerHub(Executor backing, int capacity) {
        this.backing = backing;
        this.queue = new SerialExecutor(backing, capacity, this::overflowed);
    }

    /** Sets what recovers the listeners that missed a dropped call. */
    void onOverflow(Runnable resync) {
        this.resync = resync;
    }

    private void overflowed() {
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
        dispatch(listener -> listener.playerReport(player, report));
    }

    @Override
    public void favouritesChanged() {
        dispatch(DeviceListener::favouritesChanged);
    }

    @Override
    public void sourceLost(PlayerId player, EventService service) {
        dispatch(listener -> listener.sourceLost(player, service));
    }

    @Override
    public void playerRead(PlayerId player, EventService service, PlayerReport report) {
        dispatch(listener -> listener.playerRead(player, service, report));
    }

    @Override
    public void topologyLost(long readSeq) {
        dispatch(listener -> listener.topologyLost(readSeq));
    }

    @Override
    public void favouritesLost() {
        dispatch(DeviceListener::favouritesLost);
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
        queue.execute(() -> {
            for (DeviceListener listener : listeners) {
                try {
                    call.accept(listener);
                } catch (RuntimeException e) {
                    LOG.warn("A device listener threw {}", e.getClass().getSimpleName());
                }
            }
        });
    }
}
