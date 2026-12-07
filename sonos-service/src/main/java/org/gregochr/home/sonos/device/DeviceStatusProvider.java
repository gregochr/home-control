package org.gregochr.home.sonos.device;

/** Gives the health check its counts (4c wires it). */
@FunctionalInterface
public interface DeviceStatusProvider {

    /**
     * Counts the players and subscriptions.
     *
     * @return the counts
     */
    DeviceStatus status();
}
