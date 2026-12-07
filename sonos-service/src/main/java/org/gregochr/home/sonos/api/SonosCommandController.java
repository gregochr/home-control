package org.gregochr.home.sonos.api;

import jakarta.servlet.http.HttpServletRequest;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.web.endpoint.CommandResponses;
import org.gregochr.home.platform.web.filter.ClientIdFilter;
import org.gregochr.home.sonos.command.SonosCommands;
import org.gregochr.home.sonos.command.TransportSpec;
import org.gregochr.home.sonos.command.VolumeStepSpec;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import tools.jackson.databind.JsonNode;

/**
 * The command endpoints. Each one passes its request to {@link SonosCommands}, which checks that the household is
 * reachable, resolves the room, checks the body and enqueues; then it answers 202, or the final outcome under
 * {@code Prefer: wait}. The transport and step endpoints take no body.
 */
@RestController
public class SonosCommandController {

    private final SonosCommands commands;
    private final CommandResponses responses;

    /**
     * Creates the controller.
     *
     * @param commands the command dispatcher
     * @param responses builds the answers
     */
    public SonosCommandController(SonosCommands commands, CommandResponses responses) {
        this.commands = commands;
        this.responses = responses;
    }

    /**
     * Starts playing.
     *
     * @param room the room's key
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PostMapping("/v1/rooms/{room}/play")
    public Object play(@PathVariable String room, HttpServletRequest request) {
        return transport(room, TransportSpec.Action.PLAY, request);
    }

    /**
     * Pauses.
     *
     * @param room the room's key
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PostMapping("/v1/rooms/{room}/pause")
    public Object pause(@PathVariable String room, HttpServletRequest request) {
        return transport(room, TransportSpec.Action.PAUSE, request);
    }

    /**
     * Plays if paused or stopped, and pauses if playing, judged when the command runs.
     *
     * @param room the room's key
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PostMapping("/v1/rooms/{room}/playpause")
    public Object playPause(@PathVariable String room, HttpServletRequest request) {
        return transport(room, TransportSpec.Action.PLAYPAUSE, request);
    }

    /**
     * Skips to the next track.
     *
     * @param room the room's key
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PostMapping("/v1/rooms/{room}/next")
    public Object next(@PathVariable String room, HttpServletRequest request) {
        return transport(room, TransportSpec.Action.NEXT, request);
    }

    /**
     * Goes back to the previous track.
     *
     * @param room the room's key
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PostMapping("/v1/rooms/{room}/previous")
    public Object previous(@PathVariable String room, HttpServletRequest request) {
        return transport(room, TransportSpec.Action.PREVIOUS, request);
    }

    /**
     * Raises the volume by one step, up to the room's cap.
     *
     * @param room the room's key
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PostMapping("/v1/rooms/{room}/volume/up")
    public Object volumeUp(@PathVariable String room, HttpServletRequest request) {
        return step(room, VolumeStepSpec.Direction.UP, request);
    }

    /**
     * Lowers the volume by one step, down to zero.
     *
     * @param room the room's key
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PostMapping("/v1/rooms/{room}/volume/down")
    public Object volumeDown(@PathVariable String room, HttpServletRequest request) {
        return step(room, VolumeStepSpec.Direction.DOWN, request);
    }

    /**
     * Sets the volume, clamped to the room's cap.
     *
     * @param room the room's key
     * @param body {@code {"value": 0..100}}
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PutMapping("/v1/rooms/{room}/volume")
    public Object setVolume(@PathVariable String room, @RequestBody(required = false) JsonNode body,
            HttpServletRequest request) {
        return answer(request, commands.setVolume(room, body, ClientIdFilter.clientId(request)));
    }

    /**
     * Sets every room of the room's group to one volume, each capped at its own maximum.
     *
     * @param room the room's key
     * @param body {@code {"value": 0..100}}
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PutMapping("/v1/rooms/{room}/group-volume")
    public Object groupVolume(@PathVariable String room, @RequestBody(required = false) JsonNode body,
            HttpServletRequest request) {
        return answer(request, commands.groupVolume(room, body, ClientIdFilter.clientId(request)));
    }

    private Object transport(String room, TransportSpec.Action action, HttpServletRequest request) {
        return answer(request, commands.transport(room, action, ClientIdFilter.clientId(request)));
    }

    private Object step(String room, VolumeStepSpec.Direction direction, HttpServletRequest request) {
        return answer(request, commands.volumeStep(room, direction, ClientIdFilter.clientId(request)));
    }

    private Object answer(HttpServletRequest request, CommandId id) {
        return responses.respond(request, id);
    }
}
