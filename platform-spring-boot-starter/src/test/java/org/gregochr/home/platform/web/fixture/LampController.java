package org.gregochr.home.platform.web.fixture;

import jakarta.servlet.http.HttpServletRequest;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.ResourceKind;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.CommandSpec;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.web.endpoint.CommandResponses;
import org.gregochr.home.platform.web.filter.ClientIdFilter;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The fixture's commands: what a real service's controller does, with a fake executor behind it. */
@RestController
@RequestMapping("/v1/lamps/{key}")
public class LampController {

    /** The optional body of {@code brighten}. */
    public record BrightenRequest(Integer step) {
    }

    private final CommandQueues queues;
    private final CommandResponses responses;

    /**
     * Creates the controller.
     *
     * @param queues the service's queues
     * @param responses builds the answers
     */
    public LampController(CommandQueues queues, CommandResponses responses) {
        this.queues = queues;
        this.responses = responses;
    }

    /**
     * Turns a lamp on.
     *
     * @param key the lamp
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PostMapping("/on")
    public Object on(@PathVariable String key, HttpServletRequest request) {
        return enqueue(key, LampSpecs.on(), request);
    }

    /**
     * Toggles a lamp. It takes no body and needs no content type.
     *
     * @param key the lamp
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PostMapping("/toggle")
    public Object toggle(@PathVariable String key, HttpServletRequest request) {
        return enqueue(key, LampSpecs.toggle(), request);
    }

    /**
     * Raises a lamp's brightness by an optional step, 10 by default.
     *
     * @param key the lamp
     * @param body the optional body
     * @param request the request
     * @return 202, or the waited-for outcome
     */
    @PostMapping("/brighten")
    public Object brighten(@PathVariable String key, @RequestBody(required = false) BrightenRequest body,
            HttpServletRequest request) {
        int step = body == null || body.step() == null ? 10 : body.step();
        return enqueue(key, LampSpecs.brighten(step), request);
    }

    private Object enqueue(String key, CommandSpec spec, HttpServletRequest request) {
        if (!ResourceKey.isValid(key)) {
            throw new CommandRejectedException(new Problem(ProblemType.UNKNOWN_RESOURCE, "Unknown resource",
                "No such lamp", java.util.Map.of()));
        }
        ResourceId lamp = lamp(key);
        CommandId id = queues.enqueue(lamp, spec, ClientIdFilter.clientId(request));
        return responses.respond(request, id);
    }

    /**
     * Names a lamp.
     *
     * @param key the lamp's key
     * @return its resource ID
     */
    public static ResourceId lamp(String key) {
        return new ResourceId(ResourceKey.of("lamp"), ResourceKind.of("lamps"), ResourceKey.of(key));
    }
}
