package org.gregochr.home.hue.bridge;

import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * A call to make, before it is turned into an HTTP request.
 *
 * @param method {@code GET} or {@code PUT}
 * @param path the absolute path on the bridge
 * @param body the JSON body, or null for none
 * @param callClass what the call costs at the limiter
 * @param bodyAt builds the body when the call is sent, or null if {@code body} is the body
 */
record BridgeRequest(String method, String path, String body, CallClass callClass,
        Supplier<String> bodyAt) {

    private static final Pattern SAFE_SEGMENT = Pattern.compile("[A-Za-z0-9_-]+");

    /** A call whose body is known now. */
    BridgeRequest(String method, String path, String body, CallClass callClass) {
        this(method, path, body, callClass, null);
    }

    /** Returns the call as it goes out now: with the body built now if the call has a {@code bodyAt}, else as it is. */
    BridgeRequest atSend() {
        return bodyAt == null ? this : new BridgeRequest(method, path, bodyAt.get(), callClass, bodyAt);
    }

    /** Whether the body supplier, asked now that the call has its turn, chose to send nothing. */
    boolean declined() {
        return bodyAt != null && body == null;
    }

    /** Checks that a resource id or type is safe to put in a path. */
    static String safe(String segment) {
        if (!SAFE_SEGMENT.matcher(segment).matches()) {
            throw new IllegalArgumentException("Not a Hue resource id or type: " + segment);
        }
        return segment;
    }
}
