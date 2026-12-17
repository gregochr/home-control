package org.gregochr.home.platform.core.command;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/** A recording pacer for tests: a ramp is due at its next call, or at its end; every due ramp may issue. */
final class RigPacer implements RampPacer {

    volatile Function<RampView, Optional<Long>> next = ramp -> Optional.empty();
    volatile int budget = Integer.MAX_VALUE;
    final java.util.List<RampView> declined = new java.util.concurrent.CopyOnWriteArrayList<>();

    @Override
    public Optional<Long> nextCall(RampView ramp, long nowTick) {
        return next.apply(ramp);
    }

    @Override
    public List<RampView> choose(Collection<RampView> due, long nowTick) {
        return due.stream().limit(budget).toList();
    }

    @Override
    public void declined(RampView ramp) {
        declined.add(ramp);
    }
}
