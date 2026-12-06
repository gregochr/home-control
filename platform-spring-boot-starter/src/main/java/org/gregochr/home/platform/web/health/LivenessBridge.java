package org.gregochr.home.platform.web.health;

import org.gregochr.home.platform.core.liveness.LivenessListener;
import org.gregochr.home.platform.core.liveness.LivenessReport;
import org.springframework.boot.availability.AvailabilityChangeEvent;
import org.springframework.boot.availability.LivenessState;
import org.springframework.context.ApplicationEventPublisher;

/**
 * Carries the liveness registry's overall health into Boot's availability state: a failing check publishes
 * {@link LivenessState#BROKEN}, a recovery {@link LivenessState#CORRECT}, and Boot's built-in
 * {@code livenessState} health indicator (and so {@code /actuator/health/liveness}) follows. It needs no health
 * group configuration, so nothing breaks in an application without it.
 */
public final class LivenessBridge implements LivenessListener {

    private final ApplicationEventPublisher publisher;

    /**
     * Creates the bridge.
     *
     * @param publisher where availability changes are published
     */
    public LivenessBridge(ApplicationEventPublisher publisher) {
        this.publisher = publisher;
    }

    @Override
    public void livenessChanged(LivenessReport report) {
        AvailabilityChangeEvent.publish(publisher, this, report.healthy() ? LivenessState.CORRECT
            : LivenessState.BROKEN);
    }
}
