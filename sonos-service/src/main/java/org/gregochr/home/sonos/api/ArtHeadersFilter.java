package org.gregochr.home.sonos.api;

import java.io.IOException;
import java.util.regex.Pattern;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Puts the three protective headers on every response under an art path, before anything else can answer: the
 * controller's own, the starter's {@code Origin} refusal, and the framework's 404 and 405. So no art-path response,
 * an error included, is embeddable, sniffable or scriptable.
 */
public final class ArtHeadersFilter extends OncePerRequestFilter {

    private static final Pattern ART_PATH = Pattern.compile("/v1/(?:rooms|favourites)/[^/]+/art");

    /**
     * Whether the request is for an art path, judged on the path the servlet container routes by: decoded, with
     * path parameters ({@code ;x=1}) removed. The raw request URI is never matched, because it can differ from the
     * path the controller is chosen by.
     */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String info = request.getPathInfo();
        return !ART_PATH.matcher(request.getServletPath() + (info == null ? "" : info)).matches();
    }

    /**
     * Sets the three protective headers.
     *
     * @param response the response of an art path
     */
    public static void protect(HttpServletResponse response) {
        response.setHeader("Cross-Origin-Resource-Policy", "same-origin");
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("Content-Security-Policy", "default-src 'none'; sandbox");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
        throws ServletException, IOException {
        protect(response);
        chain.doFilter(request, response);
    }
}
