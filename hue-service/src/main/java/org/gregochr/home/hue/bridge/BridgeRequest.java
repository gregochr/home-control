package org.gregochr.home.hue.bridge;

import java.time.Instant;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * A call to make, before it is turned into an HTTP request.
 *
 * @param method {@code GET} or {@code PUT}
 * @param path the absolute path on the bridge
 * @param body the JSON body, or null for none
 * @param callClass what the call costs at the limiter
 * @param bodyAt builds the body from the time the call is sent, or null if {@code body} is the body
 */
record BridgeRequest(String method, String path, String body, CallClass callClass,
        Function<Instant, String> bodyAt) {

    private static final Pattern SAFE_SEGMENT = Pattern.compile("[A-Za-z0-9_-]+");

    /** A call whose body is known now. */
    BridgeRequest(String method, String path, String body, CallClass callClass) {
        this(method, path, body, callClass, null);
    }

    /**
     * Returns the call as it goes out at the given time: with the body built from that time if the call has a
     * {@code bodyAt}, else as it is.
     */
    BridgeRequest sentAt(Instant now) {
        return bodyAt == null ? this : new BridgeRequest(method, path, bodyAt.apply(now), callClass, bodyAt);
    }

    /** Checks that a resource id or type is safe to put in a path. */
    static String safe(String segment) {
        if (!SAFE_SEGMENT.matcher(segment).matches()) {
            throw new IllegalArgumentException("Not a Hue resource id or type: " + segment);
        }
        return segment;
    }
}
