package org.gregochr.home.thermostat.device;

/** Told what the device does by itself: a zone's reading changed, or a boost ended. */
public interface DeviceListener {

    /**
     * A zone's reading changed.
     *
     * @param zone the zone's key
     * @param reading the new reading
     */
    void changed(String zone, ZoneReading reading);

    /**
     * A boost ran out by itself.
     *
     * @param zone the zone's key
     */
    void boostEnded(String zone);
}
