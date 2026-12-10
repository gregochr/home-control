package org.gregochr.home.hue.catalogue;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.state.ReportsOnline;

/** A {@link DeviceReports} that writes down every call in order. */
class RecordingReports implements DeviceReports {

    record Call(String what, ResourceId resource, Object data) {
    }

    final List<Call> calls = new ArrayList<>();

    @Override
    public void register(ResourceId resource) {
        calls.add(new Call("register", resource, null));
    }

    @Override
    public void report(ResourceId resource, ReportsOnline reported) {
        calls.add(new Call("report", resource, reported));
    }

    @Override
    public void occurrence(ResourceId resource, Object data) {
        calls.add(new Call("occurrence", resource, data));
    }

    List<Call> of(String what) {
        return calls.stream().filter(call -> call.what().equals(what)).toList();
    }

    Object lastReport(ResourceId resource) {
        return of("report").stream().filter(call -> call.resource().equals(resource)).reduce((a, b) -> b)
            .orElseThrow().data();
    }
}
