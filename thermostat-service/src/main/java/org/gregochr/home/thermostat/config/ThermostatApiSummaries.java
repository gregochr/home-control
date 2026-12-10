package org.gregochr.home.thermostat.config;

import java.util.Map;

import org.gregochr.home.platform.web.openapi.ApiSummaries;

/** The one-line summaries of thermostat-service's operations, for the OpenAPI document. */
final class ThermostatApiSummaries {

    private ThermostatApiSummaries() {
    }

    static ApiSummaries all() {
        return new ApiSummaries(Map.of(
            "PUT /v1/zones/{key}/setpoint", "Set a zone's setpoint, optionally ramping to it over rampSeconds",
            "PUT /v1/zones/{key}/mode", "Set a zone's mode: off, heat or auto",
            "POST /v1/zones/{key}/boost", "Boost a zone for some minutes (default 30); the device ends it itself",
            "GET /v1/catalogue", "The zones and schedules, with their keys"));
    }
}
