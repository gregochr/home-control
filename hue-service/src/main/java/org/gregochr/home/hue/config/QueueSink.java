package org.gregochr.home.hue.config;

import org.gregochr.home.hue.catalogue.DeviceSink;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.state.StateStore;
import org.springframework.beans.factory.ObjectProvider;

/**
 * Puts what the catalogue learns into the platform's queues and state store. The queues are fetched when a call
 * arrives, not when the sink is built, because they are built from the executor, which needs the catalogue, which
 * needs this sink.
 */
final class QueueSink implements DeviceSink {

    private final ObjectProvider<CommandQueues> queues;
    private final StateStore store;

    QueueSink(ObjectProvider<CommandQueues> queues, StateStore store) {
        this.queues = queues;
        this.store = store;
    }

    @Override
    public void register(ResourceId resource) {
        queues.getObject().register(resource);
    }

    @Override
    public void report(ResourceId resource, Object reported) {
        queues.getObject().updateReported(resource, reported);
    }

    @Override
    public void occurrence(ResourceId resource, Object data) {
        store.publishOccurrence(resource, data);
    }
}
