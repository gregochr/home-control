package org.gregochr.home.sonos.api;

import jakarta.servlet.http.HttpServletRequest;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.RampCommands;
import org.gregochr.home.platform.web.endpoint.CommandResponses;
import org.gregochr.home.platform.web.filter.ClientIdFilter;
import org.gregochr.home.sonos.command.MuteSpec;
import org.gregochr.home.sonos.command.SonosCommands;
import org.gregochr.home.sonos.command.TransportSpec;
import org.gregochr.home.sonos.command.VolumeStepSpec;
import org.gregochr.home.sonos.room.SonosProblems;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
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
     * Mutes the room's own speaker; the rest of its group keeps playing.
     *
     * @param room the room's key
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PostMapping("/v1/rooms/{room}/mute")
    public Object mute(@PathVariable String room, HttpServletRequest request) {
        return muted(room, MuteSpec.Action.MUTE, request);
    }

    /**
     * Unmutes the room's own speaker.
     *
     * @param room the room's key
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PostMapping("/v1/rooms/{room}/unmute")
    public Object unmute(@PathVariable String room, HttpServletRequest request) {
        return muted(room, MuteSpec.Action.UNMUTE, request);
    }

    /**
     * Mutes the room if it is not muted and unmutes it if it is, judged on the speaker when the command runs.
     *
     * @param room the room's key
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PostMapping("/v1/rooms/{room}/mute/toggle")
    public Object muteToggle(@PathVariable String room, HttpServletRequest request) {
        return muted(room, MuteSpec.Action.TOGGLE, request);
    }

    /**
     * Sets the volume, clamped to the room's cap.
     *
     * @param room the room's key
     * @param body {@code {"volume": 0..100}}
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
     * @param body {@code {"volume": 0..100}}
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PutMapping("/v1/rooms/{room}/group-volume")
    public Object groupVolume(@PathVariable String room, @RequestBody(required = false) JsonNode body,
            HttpServletRequest request) {
        return answer(request, commands.groupVolume(room, body, ClientIdFilter.clientId(request)));
    }

    /**
     * Joins the group of another room, the default coordinator's when the body names none.
     *
     * @param room the room's key
     * @param body {@code {"to": "room_key"}}, optional
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PostMapping("/v1/rooms/{room}/group")
    public Object group(@PathVariable String room, @RequestBody(required = false) JsonNode body,
            HttpServletRequest request) {
        return answer(request, commands.group(room, body, ClientIdFilter.clientId(request)));
    }

    /**
     * Leaves the room's group to be on its own.
     *
     * @param room the room's key
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PostMapping("/v1/rooms/{room}/ungroup")
    public Object ungroup(@PathVariable String room, HttpServletRequest request) {
        return answer(request, commands.ungroup(room, ClientIdFilter.clientId(request)));
    }

    /**
     * Joins the default coordinator's group, or leaves it if the room is already in it, judged when it runs.
     *
     * @param room the room's key
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PostMapping("/v1/rooms/{room}/group/toggle")
    public Object groupToggle(@PathVariable String room, HttpServletRequest request) {
        return answer(request, commands.groupToggle(room, ClientIdFilter.clientId(request)));
    }

    /**
     * Plays a favourite, optionally on a set of rooms at a volume.
     *
     * @param room the room's key
     * @param alias the favourite's key
     * @param body {@code {"members": [...], "volume": 0..100}}, both optional
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PostMapping("/v1/rooms/{room}/favourites/{alias}")
    public Object favourite(@PathVariable String room, @PathVariable String alias,
            @RequestBody(required = false) JsonNode body, HttpServletRequest request) {
        return answer(request, commands.favourite(room, alias, body, ClientIdFilter.clientId(request)));
    }

    /**
     * Plays a stream URL, optionally on a set of rooms at a volume.
     *
     * @param room the room's key
     * @param body {@code {"url": "...", "title": "...", "members": [...], "volume": 0..100}}
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PostMapping("/v1/rooms/{room}/stream")
    public Object stream(@PathVariable String room, @RequestBody(required = false) JsonNode body,
            HttpServletRequest request) {
        return answer(request, commands.stream(room, body, ClientIdFilter.clientId(request)));
    }

    /**
     * Plays a music service's item: a playlist, album or track replaces the queue, a station is loaded. Optionally on a
     * set of rooms at a volume.
     *
     * @param room the room's key
     * @param body {@code {"item": {"provider", "type", "id"}}} or {@code {"link": "..."}}, with {@code title},
     *     {@code members} and {@code volume} optional
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PostMapping("/v1/rooms/{room}/item")
    public Object item(@PathVariable String room, @RequestBody(required = false) JsonNode body,
            HttpServletRequest request) {
        return answer(request, commands.item(room, body, ClientIdFilter.clientId(request)));
    }

    /**
     * Ramps the room's volume along a curve, optionally pausing the room at the end. With {@code Prefer: wait} the
     * answer comes when the ramp has started, never when it ends.
     *
     * @param room the room's key
     * @param body {@code {"rampKey", "curve", "from"?, "to", "durationMs", "startAt"?, "thenOff"?}}
     * @param request the request
     * @return 202, or the waited-for answer
     */
    @PostMapping("/v1/rooms/{room}/ramp")
    public Object ramp(@PathVariable String room, @RequestBody(required = false) JsonNode body,
            HttpServletRequest request) {
        return responses.respondRamp(request, commands.ramp(room, body, ClientIdFilter.clientId(request)));
    }

    /**
     * Cancels the room's ramp.
     *
     * @param room the room's key
     * @param rampKey only the ramp with this key, or any ramp if absent
     * @param request the request
     * @return 200 with the cancelled outcome; 404 {@code no-ramp}; 409 {@code ramp-ending}
     */
    @DeleteMapping("/v1/rooms/{room}/ramp")
    public Object cancelRamp(@PathVariable String room, @RequestParam(required = false) String rampKey,
            HttpServletRequest request) {
        return switch (commands.cancelRamp(room, rampKey)) {
            case RampCommands.Cancellation.Cancelled cancelled -> responses.lookup(request, cancelled.status());
            case RampCommands.Cancellation.NoRamp none -> throw SonosProblems.noRamp();
            case RampCommands.Cancellation.Ending ending -> throw SonosProblems.rampEnding();
        };
    }

    private Object transport(String room, TransportSpec.Action action, HttpServletRequest request) {
        return answer(request, commands.transport(room, action, ClientIdFilter.clientId(request)));
    }

    private Object muted(String room, MuteSpec.Action action, HttpServletRequest request) {
        return answer(request, commands.mute(room, action, ClientIdFilter.clientId(request)));
    }

    private Object step(String room, VolumeStepSpec.Direction direction, HttpServletRequest request) {
        return answer(request, commands.volumeStep(room, direction, ClientIdFilter.clientId(request)));
    }

    private Object answer(HttpServletRequest request, CommandId id) {
        return responses.respond(request, id);
    }
}
