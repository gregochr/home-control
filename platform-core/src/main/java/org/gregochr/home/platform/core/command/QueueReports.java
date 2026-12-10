package org.gregochr.home.platform.core.command;

import java.util.Objects;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.state.ReportsOnline;

/** {@link DeviceReports} over the service's {@link CommandQueues}, which it resolves on first use. */
final class QueueReports implements DeviceReports {

    private final Supplier<CommandQueues> source;
    private volatile CommandQueues resolved;

    QueueReports(Supplier<CommandQueues> source) {
        this.source = Objects.requireNonNull(source, "queues");
    }

    @Override
    public void register(ResourceId resource) {
        Objects.requireNonNull(resource, "resource");
        queues().register(resource);
    }

    @Override
    public void report(ResourceId resource, ReportsOnline reported) {
        Objects.requireNonNull(resource, "resource");
        Objects.requireNonNull(reported, "reported");
        queues().updateReported(resource, reported);
    }

    @Override
    public void occurrence(ResourceId resource, Object data) {
        Objects.requireNonNull(resource, "resource");
        Objects.requireNonNull(data, "data");
        queues().publishOccurrence(resource, data);
    }

    private CommandQueues queues() {
        CommandQueues current = resolved;
        if (current == null) {
            current = Objects.requireNonNull(source.get(), "The supplier gave no queues");
            resolved = current;
        }
        return current;
    }
}
