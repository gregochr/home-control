package org.gregochr.home.sonos.upnp.link;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import org.gregochr.home.sonos.device.DeviceListener;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.Topology;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Fans each change out to every {@link DeviceListener}. It only queues: each call is handed to a
 * {@link SerialExecutor} on the link's threads, so the thread that made the change (a command holding a lock, the
 * NOTIFY listener) never runs a listener's work, and listeners hear changes in the order they happened. A listener
 * that throws is logged by class, and the others still run.
 */
final class ListenerHub implements DeviceListener {

    private static final Logger LOG = LoggerFactory.getLogger(ListenerHub.class);

    private final List<DeviceListener> listeners = new CopyOnWriteArrayList<>();
    private final SerialExecutor queue;

    ListenerHub(Executor backing) {
        this.queue = new SerialExecutor(backing);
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
