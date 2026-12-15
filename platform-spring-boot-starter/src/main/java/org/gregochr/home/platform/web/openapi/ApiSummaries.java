package org.gregochr.home.platform.web.openapi;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What a service says about its own API, which {@link PlatformOpenApi} adds to the OpenAPI document: a one-line
 * summary of each operation, the typed request body of each operation that takes one, and the shape of each kind of
 * resource's state. It holds text and plain records only: a service names no springdoc type, since springdoc is a test
 * dependency there.
 *
 * @param byOperation the summary of each operation, keyed {@code "METHOD /path"} (for example
 *     {@code "POST /v1/{kind}/{key}/on"})
 * @param bodies the typed request body of an operation, with the same keys
 * @param states the state of each kind of resource the service has
 */
public record ApiSummaries(Map<String, String> byOperation, Map<String, BodySpec> bodies, List<StateSpec> states) {

    /** No summaries: the platform's own only. */
    public static final ApiSummaries NONE = new ApiSummaries(Map.of(), Map.of(), List.of());

    /** Copies the maps and the list. */
    public ApiSummaries {
        byOperation = Map.copyOf(byOperation);
        bodies = Map.copyOf(bodies);
        states = List.copyOf(states);
    }

    /**
     * Summaries only, with no typed request bodies or states.
     *
     * @param byOperation the summary of each operation
     */
    public ApiSummaries(Map<String, String> byOperation) {
        this(byOperation, Map.of(), List.of());
    }

    /**
     * Summaries and typed request bodies, with no states.
     *
     * @param byOperation the summary of each operation
     * @param bodies the typed request body of an operation
     */
    public ApiSummaries(Map<String, String> byOperation, Map<String, BodySpec> bodies) {
        this(byOperation, bodies, List.of());
    }

    /**
     * Looks up one operation's summary.
     *
     * @param method the HTTP method, in capitals
     * @param path the path template
     * @return the summary, or empty
     */
    public Optional<String> of(String method, String path) {
        return Optional.ofNullable(byOperation.get(method + " " + path));
    }

    /**
     * Looks up one operation's typed request body.
     *
     * @param method the HTTP method, in capitals
     * @param path the path template
     * @return the body, or empty
     */
    public Optional<BodySpec> bodyOf(String method, String path) {
        return Optional.ofNullable(bodies.get(method + " " + path));
    }
}
