package org.gregochr.home.platform.client.follow;

import java.net.URI;
import java.util.Objects;

/**
 * Which stream is followed, and the names the follower is to use.
 *
 * @param service the service's name, as it appears in logs, liveness reasons and each {@link StreamEvent}
 * @param eventsUri the service's {@code /v1/events} URI
 * @param clientId the {@code X-Client-Id} the stream is opened with
 * @param threadName the name of the loop's thread
 * @param httpThreadPrefix the start of the names of the HTTP client's threads
 * @param livenessName the name of the loop's liveness check
 */
public record FollowedStream(String service, URI eventsUri, String clientId, String threadName,
        String httpThreadPrefix, String livenessName) {

    /** Refuses a missing part. */
    public FollowedStream {
        Objects.requireNonNull(service, "service");
        Objects.requireNonNull(eventsUri, "eventsUri");
        Objects.requireNonNull(clientId, "clientId");
        Objects.requireNonNull(threadName, "threadName");
        Objects.requireNonNull(httpThreadPrefix, "httpThreadPrefix");
        Objects.requireNonNull(livenessName, "livenessName");
    }
}
