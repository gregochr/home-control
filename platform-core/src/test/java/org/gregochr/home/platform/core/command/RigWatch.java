package org.gregochr.home.platform.core.command;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** The ramp watch of a {@link RampRig}: it records what it is asked and answers what the test set. */
final class RigWatch implements RampWatch {

    volatile WatchResult watched = WatchResult.NONE;
    volatile RuntimeException watchFailure;
    final List<Object> reportsWatched = new CopyOnWriteArrayList<>();
    final List<Object> reportsPausing = new CopyOnWriteArrayList<>();

    @Override
    public WatchResult onReport(Object previous, Object reported, RampView ramp) {
        reportsWatched.add(reported);
        if (watchFailure != null) {
            throw watchFailure;
        }
        return watched;
    }

    @Override
    public void onPausing(Object previous, Object reported, RampView ramp) {
        reportsPausing.add(reported);
        if (watchFailure != null) {
            throw watchFailure;
        }
    }
}
