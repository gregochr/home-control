package org.gregochr.home.music.library;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.state.ReportsOnline;

/** Records what the service reports, in order, and keeps the latest state of each resource. */
final class RecordingReports implements DeviceReports {

    final List<String> calls = new ArrayList<>();
    final Map<String, ReportsOnline> states = new LinkedHashMap<>();

    /** The next call whose line starts with this throws, once. */
    String failOn;

    /** Told of each call as it is made, after it is recorded. */
    Consumer<String> onCall = call -> { };

    private void record(String call) {
        if (failOn != null && call.startsWith(failOn)) {
            failOn = null;
            throw new IllegalStateException("not now");
        }
        calls.add(call);
        onCall.accept(call);
    }

    @Override
    public void register(ResourceId resource) {
        record("register " + resource.path());
    }

    @Override
    public void report(ResourceId resource, ReportsOnline reported) {
        record("report " + resource.path());
        states.put(resource.path(), reported);
    }

    @Override
    public void occurrence(ResourceId resource, Object data) {
        record("occurrence " + resource.path() + " " + data);
    }

    LibraryState home() {
        return (LibraryState) states.get("library/home");
    }

    List<String> occurrences() {
        return calls.stream().filter(call -> call.startsWith("occurrence")).toList();
    }
}
