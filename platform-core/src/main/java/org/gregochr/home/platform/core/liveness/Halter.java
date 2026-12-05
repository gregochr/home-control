package org.gregochr.home.platform.core.liveness;

/**
 * Stops the process at once. Core holds only this interface: production passes
 * {@code Runtime.getRuntime()::halt} from the Spring starter's auto-configuration, so core has no body that a test
 * could not run.
 */
@FunctionalInterface
public interface Halter {

    /**
     * Halts the process without running shutdown hooks.
     *
     * @param status the exit status
     */
    void halt(int status);
}
