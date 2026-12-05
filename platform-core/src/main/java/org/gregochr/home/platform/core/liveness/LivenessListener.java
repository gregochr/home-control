package org.gregochr.home.platform.core.liveness;

/** Told when the overall liveness of a {@link LivenessRegistry} changes between healthy and failing. */
@FunctionalInterface
public interface LivenessListener {

    /**
     * Called after an evaluation whose overall health differs from the one before. It runs on the thread that
     * evaluated the registry, so it must not block.
     *
     * @param report the evaluation that changed the overall health
     */
    void livenessChanged(LivenessReport report);
}
