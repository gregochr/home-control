package org.gregochr.home.platform.web.openapi;

import java.util.Map;
import java.util.Optional;

/**
 * A service's one-line summaries for its own operations, which {@link PlatformOpenApi} adds to the OpenAPI document.
 * It holds text and plain records only: a service names no springdoc type, since springdoc is a test dependency
 * there. It also names the request body of an operation that takes a typed one, so the document can tell a valid
 * body from a refused one.
 *
 * @param byOperation the summary of each operation, keyed {@code "METHOD /path"} (for example
 *     {@code "POST /v1/{kind}/{key}/on"})
 * @param bodies the typed request body of an operation, with the same keys
 */
public record ApiSummaries(Map<String, String> byOperation, Map<String, IntegerBody> bodies) {

    /** No summaries: the platform's own only. */
    public static final ApiSummaries NONE = new ApiSummaries(Map.of(), Map.of());

    /** Copies the maps. */
    public ApiSummaries {
        byOperation = Map.copyOf(byOperation);
        bodies = Map.copyOf(bodies);
    }

    /**
     * Summaries only, with no typed request bodies.
     *
     * @param byOperation the summary of each operation
     */
    public ApiSummaries(Map<String, String> byOperation) {
        this(byOperation, Map.of());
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
    public Optional<IntegerBody> bodyOf(String method, String path) {
        return Optional.ofNullable(bodies.get(method + " " + path));
    }
}
