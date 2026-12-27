package org.gregochr.home.admin.view;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The security headers every response of the app carries (STEP-8 decision 6). The filter only applies what this says,
 * so the rule has a unit test and a mutation score and the filter has no branch.
 */
public final class SecurityHeaders {

    /**
     * The CSP: no script source at all, so no script runs even if markup were injected. A form may only send to the
     * app itself: the Music page's search is the one form there is (STEP-12B section 5).
     */
    public static final String CONTENT_SECURITY_POLICY = "default-src 'none'; style-src 'self'; img-src 'self'; "
        + "base-uri 'none'; form-action 'self'; frame-ancestors 'none'";

    private SecurityHeaders() {
    }

    /**
     * Gives the headers for every response, set before the chain runs. {@code Cache-Control: no-store} is among them
     * for every path: the resource handler replaces it with its own {@code no-cache} for a static file that exists,
     * and a file that is missing keeps it.
     *
     * @return the headers
     */
    public static Map<String, String> headers() {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Security-Policy", CONTENT_SECURITY_POLICY);
        headers.put("X-Frame-Options", "DENY");
        headers.put("X-Content-Type-Options", "nosniff");
        headers.put("Referrer-Policy", "no-referrer");
        headers.put("Cross-Origin-Opener-Policy", "same-origin");
        headers.put("Cross-Origin-Resource-Policy", "same-origin");
        headers.put("Cache-Control", "no-store");
        return headers;
    }
}
