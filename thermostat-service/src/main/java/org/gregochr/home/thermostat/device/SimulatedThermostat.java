package org.gregochr.home.thermostat.device;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Deadline;

/**
 * A thermostat that exists only in memory. Each {@link #tick()} moves every zone one step: the setpoint towards its
 * ramp's end, the temperature towards the setpoint (heating) or the ambient temperature, and a boost to its end.
 * Time for the boost is the platform's monotonic ticker; everything else counts ticks.
 */
public final class SimulatedThermostat implements ThermostatDevice {

    /** Degrees a heating zone gains in one tick. */
    static final double HEAT_STEP = 0.2;
    /** Degrees an unheated zone loses in one tick, until it is at the ambient temperature. */
    static final double COOL_STEP = 0.1;
    /** Below the setpoint by this much, a zone calls for heat. */
    static final double HYSTERESIS = 0.3;

    private final LongSupplier ticker;
    private final Duration tickLength;
    private final double ambientC;
    private final Map<String, Zone> zones = new ConcurrentHashMap<>();
    private final List<DeviceListener> listeners = new CopyOnWriteArrayList<>();
    private final AtomicBoolean online = new AtomicBoolean(true);

    /**
     * Creates the device with no zones.
     *
     * @param ticker the monotonic source a boost is timed on
     * @param tickLength how much time one {@link #tick()} stands for, to turn a ramp into steps
     * @param ambientC the temperature an unheated zone falls to
     */
    public SimulatedThermostat(LongSupplier ticker, Duration tickLength, double ambientC) {
        this.ticker = ticker;
        this.tickLength = tickLength;
        this.ambientC = ambientC;
    }

    /**
     * Adds a zone.
     *
     * @param key the zone's key
     * @param temperatureC where it starts
     * @param setpointC its setpoint
     */
    public void addZone(String key, double temperatureC, double setpointC) {
        zones.put(key, new Zone(temperatureC, setpointC));
    }

    /**
     * Makes the device reachable or not, for tests and for trying the service's offline answers.
     *
     * @param value true for reachable
     */
    public void online(boolean value) {
        online.set(value);
    }

    @Override
    public boolean online() {
        return online.get();
    }

    @Override
    public Set<String> zones() {
        return Set.copyOf(zones.keySet());
    }

    @Override
    public Optional<ZoneReading> read(String zone) {
        Zone found = zones.get(zone);
        return found == null ? Optional.empty() : Optional.of(found.reading());
    }

    @Override
    public boolean setSetpoint(String zone, double setpointC, Duration ramp) {
        Zone found = zones.get(zone);
        if (found == null) {
            return false;
        }
        long rampTicks = ramp == null ? 0 : (ramp.toMillis() + tickLength.toMillis() - 1) / tickLength.toMillis();
        found.setSetpoint(setpointC, rampTicks);
        announce(zone, found);
        return true;
    }

    @Override
    public boolean setMode(String zone, ThermostatMode mode) {
        Zone found = zones.get(zone);
        if (found == null) {
            return false;
        }
        found.setMode(mode);
        announce(zone, found);
        return true;
    }

    @Override
    public boolean boost(String zone, double setpointC, Duration length) {
        Zone found = zones.get(zone);
        if (found == null) {
            return false;
        }
        found.boost(setpointC, Deadline.after(ticker, length));
        announce(zone, found);
        return true;
    }

    @Override
    public void addListener(DeviceListener listener) {
        listeners.add(listener);
    }

    /** Moves every zone one step and tells the listeners about each zone that changed. */
    public void tick() {
        zones.forEach((key, zone) -> {
            Zone.Step step = zone.step(ambientC);
            if (step.changed()) {
                announce(key, zone);
            }
            if (step.boostEnded()) {
                listeners.forEach(listener -> listener.boostEnded(key));
            }
        });
    }

    private void announce(String key, Zone zone) {
        ZoneReading reading = zone.reading();
        listeners.forEach(listener -> listener.changed(key, reading));
    }

    /** One zone's mutable state, guarded by its own monitor. */
    private static final class Zone {

        /** What one tick did. */
        record Step(boolean changed, boolean boostEnded) {
        }

        private double temperatureC;
        private double setpointC;
        private double targetC;
        private double rampStepC;
        private ThermostatMode mode = ThermostatMode.HEAT;
        private boolean heating;
        private Deadline boostEnd;
        private double beforeBoostC;

        Zone(double temperatureC, double setpointC) {
            this.temperatureC = temperatureC;
            this.setpointC = setpointC;
            this.targetC = setpointC;
        }

        synchronized ZoneReading reading() {
            Long remaining = boostEnd == null ? null : Math.max(0, boostEnd.remaining().toSeconds());
            return new ZoneReading(round(temperatureC), round(setpointC), mode, heating, remaining);
        }

        synchronized void setSetpoint(double target, long rampTicks) {
            boostEnd = null;
            targetC = target;
            rampStepC = rampTicks <= 1 ? 0 : Math.abs(target - setpointC) / rampTicks;
            if (rampStepC == 0) {
                setpointC = target;
            }
            heating = shouldHeat();
        }

        synchronized void setMode(ThermostatMode newMode) {
            mode = newMode;
            heating = shouldHeat();
        }

        synchronized void boost(double target, Deadline end) {
            if (boostEnd == null) {
                beforeBoostC = targetC;
            }
            boostEnd = end;
            targetC = target;
            setpointC = target;
            rampStepC = 0;
            heating = shouldHeat();
        }

        synchronized Step step(double ambientC) {
            ZoneReading before = reading();
            boolean ended = boostEnd != null && boostEnd.hasPassed();
            if (ended) {
                boostEnd = null;
                targetC = beforeBoostC;
                setpointC = beforeBoostC;
            } else if (rampStepC > 0) {
                double gap = targetC - setpointC;
                if (Math.abs(gap) <= rampStepC) {
                    setpointC = targetC;
                    rampStepC = 0;
                } else {
                    setpointC += Math.signum(gap) * rampStepC;
                }
            }
            heating = shouldHeat();
            if (heating) {
                temperatureC = round(temperatureC + HEAT_STEP);
            } else if (temperatureC > ambientC) {
                temperatureC = round(Math.max(ambientC, temperatureC - COOL_STEP));
            }
            return new Step(!before.equals(reading()), ended);
        }

        private boolean shouldHeat() {
            return mode != ThermostatMode.OFF && temperatureC < setpointC - (heating ? 0 : HYSTERESIS);
        }

        private static double round(double value) {
            return Math.round(value * 10.0) / 10.0;
        }
    }
}
