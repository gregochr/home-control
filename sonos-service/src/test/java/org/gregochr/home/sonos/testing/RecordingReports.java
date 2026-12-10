package org.gregochr.home.sonos.testing;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.state.ReportsOnline;

/** A {@link DeviceReports} that writes down what it is given. */
public class RecordingReports implements DeviceReports {

    /** One report. */
    public record Report(ResourceId resource, Object state) {
    }

    private final List<String> order = new ArrayList<>();
    private final List<ResourceId> registered = new ArrayList<>();
    private final List<Report> reports = new ArrayList<>();
    private final Map<ResourceId, Object> latest = new LinkedHashMap<>();
    private final List<Object> occurrences = new ArrayList<>();

    @Override
    public synchronized void register(ResourceId resource) {
        registered.add(resource);
        order.add("register " + resource.path());
    }

    @Override
    public synchronized void report(ResourceId resource, ReportsOnline reported) {
        reports.add(new Report(resource, reported));
        latest.put(resource, reported);
        order.add("report " + resource.path());
    }

    @Override
    public synchronized void occurrence(ResourceId resource, Object data) {
        occurrences.add(data);
        order.add("occurrence " + resource.path());
    }

    /** What happened, in order, as text such as {@code register rooms/lounge}. */
    public synchronized List<String> order() {
        return List.copyOf(order);
    }

    /** The resources registered, in order. */
    public synchronized List<ResourceId> registered() {
        return List.copyOf(registered);
    }

    /** Every report, in order. */
    public synchronized List<Report> reports() {
        return List.copyOf(reports);
    }

    /** The last state reported for each resource. */
    public synchronized Map<ResourceId, Object> latest() {
        return Map.copyOf(latest);
    }

    /** The data of each occurrence, in order. */
    public synchronized List<Object> occurrences() {
        return List.copyOf(occurrences);
    }
}
