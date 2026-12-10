package org.gregochr.home.thermostat.command;

import java.time.Duration;

import org.gregochr.home.thermostat.device.ThermostatMode;
import org.gregochr.home.thermostat.zone.ThermostatProblems;

import tools.jackson.databind.JsonNode;

/** Checks command bodies; each rule failure is a 400 {@code invalid-request}. */
final class Validation {

    static final double MIN_C = 5.0;
    static final double MAX_C = 30.0;
    static final double DEFAULT_BOOST_C = 22.0;
    static final int DEFAULT_BOOST_MINUTES = 30;
    static final int MAX_BOOST_MINUTES = 180;
    static final int MAX_RAMP_SECONDS = 86_400;

    private Validation() {
    }

    static SetpointSpec setpoint(JsonNode body) {
        double setpoint = temperature(body, "setpointC", null);
        JsonNode ramp = body == null ? null : body.get("rampSeconds");
        if (ramp == null || ramp.isNull()) {
            return new SetpointSpec(setpoint, null);
        }
        if (!ramp.isIntegralNumber() || ramp.asInt() < 1 || ramp.asInt() > MAX_RAMP_SECONDS) {
            throw ThermostatProblems.invalid("rampSeconds must be a whole number from 1 to " + MAX_RAMP_SECONDS);
        }
        return new SetpointSpec(setpoint, Duration.ofSeconds(ramp.asInt()));
    }

    static ModeSpec mode(JsonNode body) {
        JsonNode mode = body == null ? null : body.get("mode");
        if (mode == null || !mode.isString()) {
            throw ThermostatProblems.invalid("mode must be off, heat or auto");
        }
        return new ModeSpec(ThermostatMode.parse(mode.asString())
            .orElseThrow(() -> ThermostatProblems.invalid("mode must be off, heat or auto")));
    }

    static BoostSpec boost(JsonNode body) {
        double setpoint = temperature(body, "setpointC", DEFAULT_BOOST_C);
        JsonNode minutes = body == null ? null : body.get("minutes");
        if (minutes == null || minutes.isNull()) {
            return new BoostSpec(setpoint, Duration.ofMinutes(DEFAULT_BOOST_MINUTES));
        }
        if (!minutes.isIntegralNumber() || minutes.asInt() < 1 || minutes.asInt() > MAX_BOOST_MINUTES) {
            throw ThermostatProblems.invalid("minutes must be a whole number from 1 to " + MAX_BOOST_MINUTES);
        }
        return new BoostSpec(setpoint, Duration.ofMinutes(minutes.asInt()));
    }

    private static double temperature(JsonNode body, String field, Double fallback) {
        JsonNode value = body == null ? null : body.get(field);
        if (value == null || value.isNull()) {
            if (fallback == null) {
                throw ThermostatProblems.invalid(field + " is required");
            }
            return fallback;
        }
        if (!value.isNumber() || value.asDouble() < MIN_C || value.asDouble() > MAX_C) {
            throw ThermostatProblems.invalid(field + " must be a number from " + MIN_C + " to " + MAX_C);
        }
        return value.asDouble();
    }
}
