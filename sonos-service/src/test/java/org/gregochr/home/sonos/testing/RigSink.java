package org.gregochr.home.sonos.testing;

import java.util.function.Supplier;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.state.ReportsOnline;

/** The reports of a {@link SonosRig}: the platform's own, with a hook that runs before every report. */
final class RigSink implements DeviceReports {

    private final DeviceReports reports;
    private final Runnable onReport;

    RigSink(Supplier<CommandQueues> queues, Runnable onReport) {
        this.reports = DeviceReports.of(queues);
        this.onReport = onReport;
    }

    @Override
    public void register(ResourceId resource) {
        reports.register(resource);
    }

    @Override
    public void report(ResourceId resource, ReportsOnline reported) {
        onReport.run();
        reports.report(resource, reported);
    }

    @Override
    public void occurrence(ResourceId resource, Object data) {
        reports.occurrence(resource, data);
    }
}
