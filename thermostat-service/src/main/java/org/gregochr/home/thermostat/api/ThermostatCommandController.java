package org.gregochr.home.thermostat.api;

import jakarta.servlet.http.HttpServletRequest;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.web.endpoint.CommandResponses;
import org.gregochr.home.platform.web.filter.ClientIdFilter;
import org.gregochr.home.thermostat.command.ThermostatCommands;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import tools.jackson.databind.JsonNode;

/**
 * The command endpoints. Each one passes its request to {@link ThermostatCommands}, then answers 202, or the final
 * outcome under {@code Prefer: wait}.
 */
@RestController
public class ThermostatCommandController {

    private final ThermostatCommands commands;
    private final CommandResponses responses;

    /**
     * Creates the controller.
     *
     * @param commands the command dispatcher
     * @param responses builds the answers
     */
    public ThermostatCommandController(ThermostatCommands commands, CommandResponses responses) {
        this.commands = commands;
        this.responses = responses;
    }

    /**
     * Sets a zone's setpoint.
     *
     * @param key the zone's key
     * @param body {@code {setpointC, rampSeconds?}}
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PutMapping("/v1/zones/{key}/setpoint")
    public Object setpoint(@PathVariable String key, @RequestBody(required = false) JsonNode body,
            HttpServletRequest request) {
        return answer(request, commands.setpoint(key, body, ClientIdFilter.clientId(request)));
    }

    /**
     * Sets a zone's mode.
     *
     * @param key the zone's key
     * @param body {@code {mode}}
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PutMapping("/v1/zones/{key}/mode")
    public Object mode(@PathVariable String key, @RequestBody(required = false) JsonNode body,
            HttpServletRequest request) {
        return answer(request, commands.mode(key, body, ClientIdFilter.clientId(request)));
    }

    /**
     * Boosts a zone for a while.
     *
     * @param key the zone's key
     * @param body the optional body {@code {setpointC?, minutes?}}
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PostMapping("/v1/zones/{key}/boost")
    public Object boost(@PathVariable String key, @RequestBody(required = false) JsonNode body,
            HttpServletRequest request) {
        return answer(request, commands.boost(key, body, ClientIdFilter.clientId(request)));
    }

    private Object answer(HttpServletRequest request, CommandId id) {
        return responses.respond(request, id);
    }
}
