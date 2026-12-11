package org.gregochr.home.admin.view;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The security headers every response of the app carries (STEP-8 decision 6). The filter only applies what this says,
 * so the rule has a unit test and a mutation score and the filter has no branch.
 */
public final class SecurityHeaders {

    /** The CSP: no script source at all, so no script runs even if markup were injected. */
    public static final String CONTENT_SECURITY_POLICY = "default-src 'none'; style-src 'self'; img-src 'self'; "
        + "base-uri 'none'; form-action 'none'; frame-ancestors 'none'";

    /** The path prefix of the stylesheet, which has its own caching rule. */
    public static final String STATIC_PREFIX = "/static/";

    private SecurityHeaders() {
    }

    /**
     * Gives the headers for a response.
     *
     * @param path the request path
     * @return the headers; {@code Cache-Control: no-store} is included for everything but the static files, which
     *     set their own
     */
    public static Map<String, String> forPath(String path) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Security-Policy", CONTENT_SECURITY_POLICY);
        headers.put("X-Frame-Options", "DENY");
        headers.put("X-Content-Type-Options", "nosniff");
        headers.put("Referrer-Policy", "no-referrer");
        headers.put("Cross-Origin-Opener-Policy", "same-origin");
        headers.put("Cross-Origin-Resource-Policy", "same-origin");
        if (path == null || !path.startsWith(STATIC_PREFIX)) {
            headers.put("Cache-Control", "no-store");
        }
        return headers;
    }
}
