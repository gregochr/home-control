package org.gregochr.home.hue.api;

import jakarta.servlet.http.HttpServletRequest;

import org.gregochr.home.hue.command.BrightnessStepSpec;
import org.gregochr.home.hue.command.HueCommands;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.web.endpoint.CommandResponses;
import org.gregochr.home.platform.web.filter.ClientIdFilter;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import tools.jackson.databind.JsonNode;

/**
 * The command endpoints (PLAN 6.1). Each one passes its request to {@link HueCommands}, which checks that the bridge
 * is up, resolves the key, checks the body and enqueues; then it answers 202, or the final outcome under
 * {@code Prefer: wait}. A body is optional wherever every field is.
 */
@RestController
public class HueCommandController {

    private final HueCommands commands;
    private final CommandResponses responses;

    /**
     * Creates the controller.
     *
     * @param commands the command dispatcher
     * @param responses builds the answers
     */
    public HueCommandController(HueCommands commands, CommandResponses responses) {
        this.commands = commands;
        this.responses = responses;
    }

    /**
     * Turns a room or zone on.
     *
     * @param kind {@code rooms} or {@code zones}
     * @param key the group's key
     * @param body the optional body, {@code {transitionMs}}
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PostMapping("/v1/{kind:rooms|zones}/{key}/on")
    public Object on(@PathVariable String kind, @PathVariable String key,
            @RequestBody(required = false) JsonNode body, HttpServletRequest request) {
        return answer(request, commands.on(kind, key, body, ClientIdFilter.clientId(request)));
    }

    /**
     * Turns a room or zone off.
     *
     * @param kind {@code rooms} or {@code zones}
     * @param key the group's key
     * @param body the optional body, {@code {transitionMs}}
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PostMapping("/v1/{kind:rooms|zones}/{key}/off")
    public Object off(@PathVariable String kind, @PathVariable String key,
            @RequestBody(required = false) JsonNode body, HttpServletRequest request) {
        return answer(request, commands.off(kind, key, body, ClientIdFilter.clientId(request)));
    }

    /**
     * Toggles a room or zone.
     *
     * @param kind {@code rooms} or {@code zones}
     * @param key the group's key
     * @param body the optional body, {@code {transitionMs}}
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PostMapping("/v1/{kind:rooms|zones}/{key}/toggle")
    public Object toggle(@PathVariable String kind, @PathVariable String key,
            @RequestBody(required = false) JsonNode body, HttpServletRequest request) {
        return answer(request, commands.toggle(kind, key, body, ClientIdFilter.clientId(request)));
    }

    /**
     * Steps the brightness of a room or zone up (STEP-10); from off it turns on at the step.
     *
     * @param kind {@code rooms} or {@code zones}
     * @param key the group's key
     * @param body the optional body, {@code {step, transitionMs}}
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PostMapping("/v1/{kind:rooms|zones}/{key}/brightness/up")
    public Object brightnessUp(@PathVariable String kind, @PathVariable String key,
            @RequestBody(required = false) JsonNode body, HttpServletRequest request) {
        return answer(request, commands.brightness(kind, key, BrightnessStepSpec.Direction.UP, body,
            ClientIdFilter.clientId(request)));
    }

    /**
     * Steps the brightness of a room or zone down (STEP-10); it never turns the lights off.
     *
     * @param kind {@code rooms} or {@code zones}
     * @param key the group's key
     * @param body the optional body, {@code {step, transitionMs}}
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PostMapping("/v1/{kind:rooms|zones}/{key}/brightness/down")
    public Object brightnessDown(@PathVariable String kind, @PathVariable String key,
            @RequestBody(required = false) JsonNode body, HttpServletRequest request) {
        return answer(request, commands.brightness(kind, key, BrightnessStepSpec.Direction.DOWN, body,
            ClientIdFilter.clientId(request)));
    }

    /**
     * Sets any of {@code on}, {@code brightness} and {@code mirek}, with an optional {@code transitionMs}, in one
     * bridge call.
     *
     * @param kind {@code rooms} or {@code zones}
     * @param key the group's key
     * @param body the body
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PutMapping("/v1/{kind:rooms|zones}/{key}/light")
    public Object light(@PathVariable String kind, @PathVariable String key,
            @RequestBody(required = false) JsonNode body, HttpServletRequest request) {
        return answer(request, commands.light(kind, key, body, ClientIdFilter.clientId(request)));
    }

    /**
     * Recalls a scene, on the queue of its group.
     *
     * @param scene the scene's key
     * @param body the optional body, {@code {transitionMs, brightness, mode}}
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PostMapping("/v1/scenes/{scene}/recall")
    public Object recall(@PathVariable String scene, @RequestBody(required = false) JsonNode body,
            HttpServletRequest request) {
        return answer(request, commands.recall(scene, body, ClientIdFilter.clientId(request)));
    }

    /**
     * Turns everything off.
     *
     * @param body the optional body, {@code {transitionMs}}
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PostMapping("/v1/bridge/home/all-off")
    public Object allOff(@RequestBody(required = false) JsonNode body, HttpServletRequest request) {
        return answer(request, commands.allOff(body, ClientIdFilter.clientId(request)));
    }

    /**
     * Remembers every light of a room or zone as it is now.
     *
     * @param kind {@code rooms} or {@code zones}
     * @param key the group's key
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PostMapping("/v1/{kind:rooms|zones}/{key}/snapshot")
    public Object snapshot(@PathVariable String kind, @PathVariable String key, HttpServletRequest request) {
        return answer(request, commands.snapshot(kind, key, ClientIdFilter.clientId(request)));
    }

    /**
     * Fades a room or zone back to its snapshot.
     *
     * @param kind {@code rooms} or {@code zones}
     * @param key the group's key
     * @param body {@code {transitionMs}} or {@code {positionMs, durationMs}}
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PostMapping("/v1/{kind:rooms|zones}/{key}/snapshot/restore")
    public Object restore(@PathVariable String kind, @PathVariable String key,
            @RequestBody(required = false) JsonNode body, HttpServletRequest request) {
        return answer(request, commands.restore(kind, key, body, ClientIdFilter.clientId(request)));
    }

    /**
     * Starts a ramp: a brightness, a colour temperature or both moving along a curve (STEP-9 2.1). It answers 202 at
     * once; {@code Prefer: wait} answers when the ramp has started, never when it ends.
     *
     * @param kind {@code rooms} or {@code zones}
     * @param key the group's key
     * @param body the body
     * @param request the request
     * @return 202, or 202 {@code running} with {@code Preference-Applied} once the ramp has started
     */
    @PostMapping("/v1/{kind:rooms|zones}/{key}/ramp")
    public Object ramp(@PathVariable String kind, @PathVariable String key,
            @RequestBody(required = false) JsonNode body, HttpServletRequest request) {
        return responses.respondRamp(request, commands.ramp(kind, key, body, ClientIdFilter.clientId(request)));
    }

    /**
     * Deletes the ramp on a room or zone, or only the one named by {@code rampKey}. It is synchronous, makes no
     * bridge call on the request thread and works while the bridge is offline.
     *
     * @param kind {@code rooms} or {@code zones}
     * @param key the group's key
     * @param rampKey the ramp's key, or absent for any
     * @return 200 with the cancelled ramp command, or 404 {@code no-ramp}
     */
    @DeleteMapping("/v1/{kind:rooms|zones}/{key}/ramp")
    public ResponseEntity<?> deleteRamp(@PathVariable String kind, @PathVariable String key,
            @RequestParam(required = false) String rampKey) {
        return responses.cancellation(commands.deleteRamp(kind, key, rampKey));
    }

    private Object answer(HttpServletRequest request, CommandId id) {
        return responses.respond(request, id);
    }
}
