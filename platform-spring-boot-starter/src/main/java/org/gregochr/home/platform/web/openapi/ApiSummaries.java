package org.gregochr.home.platform.web.openapi;

import java.util.Map;
import java.util.Optional;

/**
 * A service's one-line summaries for its own operations, which {@link PlatformOpenApi} adds to the OpenAPI document.
 * It holds text only: a service names no springdoc type, since springdoc is a test dependency there.
 *
 * @param byOperation the summary of each operation, keyed {@code "METHOD /path"} (for example
 *     {@code "POST /v1/{kind}/{key}/on"})
 */
public record ApiSummaries(Map<String, String> byOperation) {

    /** No summaries: the platform's own only. */
    public static final ApiSummaries NONE = new ApiSummaries(Map.of());

    /** Copies the map. */
    public ApiSummaries {
        byOperation = Map.copyOf(byOperation);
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
}
