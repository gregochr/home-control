package org.gregochr.home.thermostat.zone;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.thermostat.device.ThermostatDevice;

/** What {@code GET /v1/catalogue} lists: the zones the device has, and their schedules. */
public final class ZoneCatalogue {

    /**
     * The catalogue's body.
     *
     * @param zones the zone keys, sorted
     * @param schedules the schedule keys, sorted
     */
    public record Body(List<String> zones, List<String> schedules) {
    }

    private final ThermostatDevice device;

    /**
     * Creates the catalogue.
     *
     * @param device the device
     */
    public ZoneCatalogue(ThermostatDevice device) {
        this.device = device;
    }

    /**
     * Tells whether the thermostat is reachable.
     *
     * @return true if it is
     */
    public boolean online() {
        return device.online();
    }

    /**
     * Returns the keys of the zones.
     *
     * @return the keys, sorted
     */
    public Set<String> keys() {
        return new TreeSet<>(device.zones());
    }

    /**
     * Tells whether a key names a zone.
     *
     * @param key the text from the path
     * @return true if it does
     */
    public boolean has(String key) {
        return ResourceKey.isValid(key) && device.zones().contains(key);
    }

    /**
     * Builds the body.
     *
     * @return the body
     */
    public Body body() {
        List<String> keys = List.copyOf(keys());
        return new Body(keys, keys);
    }
}
