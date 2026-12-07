package org.gregochr.home.hue.bridge;

/**
 * A call to make, before it is turned into an HTTP request.
 *
 * @param method {@code GET} or {@code PUT}
 * @param path the absolute path on the bridge
 * @param body the JSON body, or null for none
 * @param callClass what the call costs at the limiter
 */
record BridgeRequest(String method, String path, String body, CallClass callClass) {

    /** Returns this call with another body. */
    BridgeRequest withBody(String newBody) {
        return new BridgeRequest(method, path, newBody, callClass);
    }
}
