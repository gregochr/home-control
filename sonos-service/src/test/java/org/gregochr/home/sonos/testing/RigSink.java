package org.gregochr.home.sonos.testing;

import java.util.function.Supplier;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.sonos.room.DeviceSink;

/** The sink of a {@link SonosRig}: reports go to the rig's queues, occurrences straight to its store. */
final class RigSink implements DeviceSink {

    private final StateStore store;
    private final Supplier<CommandQueues> queues;
    private final Runnable onReport;

    RigSink(StateStore store, Supplier<CommandQueues> queues, Runnable onReport) {
        this.onReport = onReport;
        this.store = store;
        this.queues = queues;
    }

    @Override
    public void register(ResourceId resource) {
        queues.get().register(resource);
    }

    @Override
    public void report(ResourceId resource, Object reported) {
        onReport.run();
        queues.get().updateReported(resource, reported);
    }

    @Override
    public void occurrence(ResourceId resource, Object data) {
        store.publishOccurrence(resource, data);
    }
}
