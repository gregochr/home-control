package org.gregochr.home.music.library;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.state.ReportsOnline;

/** Records what the service reports, in order, and keeps the latest state of each resource. */
final class RecordingReports implements DeviceReports {

    final List<String> calls = new ArrayList<>();
    final Map<String, ReportsOnline> states = new LinkedHashMap<>();

    /** Makes the next report of an entry throw. */
    boolean failOnce;

    @Override
    public void register(ResourceId resource) {
        calls.add("register " + resource.path());
    }

    @Override
    public void report(ResourceId resource, ReportsOnline reported) {
        if (failOnce && resource.path().startsWith("entries/")) {
            failOnce = false;
            throw new IllegalStateException("not now");
        }
        calls.add("report " + resource.path());
        states.put(resource.path(), reported);
    }

    @Override
    public void occurrence(ResourceId resource, Object data) {
        calls.add("occurrence " + resource.path() + " " + data);
    }

    LibraryState home() {
        return (LibraryState) states.get("library/home");
    }

    List<String> occurrences() {
        return calls.stream().filter(call -> call.startsWith("occurrence")).toList();
    }
}
