package org.gregochr.home.admin.client;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The headers the art relay answers with (STEP-8 8d). They replace the page's own {@code Content-Security-Policy} and
 * {@code Cache-Control}, so the servlet sets each with {@code setHeader} and each appears once. Nothing the service
 * sent is passed on.
 */
public final class ArtHeaders {

    /** The policy of an image: nothing may load from it, and a body opened directly can run nothing. */
    public static final String CONTENT_SECURITY_POLICY = "default-src 'none'; sandbox";

    /** What a browser may do with an image whose id is the one the page asked for: keep it for a day. */
    public static final String CACHE_IMMUTABLE = "private, max-age=86400, immutable";

    /** What a browser does with anything else: keep nothing. */
    public static final String CACHE_NONE = "no-store";

    private ArtHeaders() {
    }

    /**
     * Gives the headers of an answer, in the order they are set.
     *
     * @param answer what the relay came to
     * @return the headers: an image's type, length and cache policy and the protective headers, or the protective
     *     headers and {@code no-store} for nothing
     */
    public static Map<String, String> of(ArtRelay.Answer answer) {
        Map<String, String> headers = new LinkedHashMap<>();
        if (answer instanceof ArtRelay.Answer.Image image) {
            headers.put("Content-Type", image.type().mime());
            headers.put("Content-Length", Integer.toString(image.size()));
            headers.put("Cache-Control", image.immutable() ? CACHE_IMMUTABLE : CACHE_NONE);
        } else {
            headers.put("Cache-Control", CACHE_NONE);
        }
        headers.put("Content-Security-Policy", CONTENT_SECURITY_POLICY);
        headers.put("X-Content-Type-Options", "nosniff");
        headers.put("Cross-Origin-Resource-Policy", "same-origin");
        return headers;
    }
}
