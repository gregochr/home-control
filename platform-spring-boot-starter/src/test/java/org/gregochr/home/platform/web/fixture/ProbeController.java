package org.gregochr.home.platform.web.fixture;

import java.util.Map;

import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.slf4j.MDC;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Small endpoints that let tests see the request context the filters set up, and trigger failures. */
@RestController
public class ProbeController {

    /**
     * Shows the MDC the logging filter set for this request.
     *
     * @return the client and remote address as the MDC holds them
     */
    @GetMapping("/v1/probe/mdc")
    public Map<String, String> mdc() {
        return Map.of("client", String.valueOf(MDC.get("client")), "remote", String.valueOf(MDC.get("remote")));
    }

    /**
     * Fails with a message that must never reach a response.
     *
     * @return never
     */
    @GetMapping("/v1/probe/boom")
    public String boom() {
        throw new IllegalStateException("secret internal detail");
    }

    /**
     * Rejects with the problem of a given type, so tests can see every type on the wire.
     *
     * @param type the problem type's enum name, such as {@code QUEUE_FULL}
     * @return never
     */
    @GetMapping("/v1/probe/problem/{type}")
    public String problem(@PathVariable ProblemType type) {
        throw new CommandRejectedException(new Problem(type, "Probe " + type.slug(), "Raised by the probe",
            Map.of("probe", "yes")));
    }

    /**
     * Reads a whole body, so tests can exercise the body limit.
     *
     * @param body the body
     * @return its length
     */
    @PostMapping("/v1/probe/echo")
    public Map<String, Integer> echo(@RequestBody String body) {
        return Map.of("length", body.length());
    }
}
