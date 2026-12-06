package org.gregochr.home.platform.web.filter;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * The deny-by-default gate in front of every path except {@code /actuator/health} and its probes (docs/PLAN.md
 * section 3.5). No v1 client is a browser, so:
 * <ul>
 *   <li>any request with an {@code Origin} header, {@code null} included, is 403 {@code forbidden-origin}: that
 *       stops cross-site and DNS-rebinding POSTs;
 *   <li>a {@code Host} that is not an IP literal, {@code localhost} or in {@code home.allowed-hosts} is the same
 *       403: that stops a rebinding page's GETs.
 * </ul>
 * The health exemption compares the raw request URI with three exact paths, so an encoded or dot-segment spelling
 * fails closed. It never sends CORS headers, and the registration covers every dispatch type. This is where a
 * token check would slot in later. A rejection is logged with the remote address and the reason, never the
 * header's value.
 */
public final class OriginRejectingFilter extends OncePerRequestFilter {

    private static final Logger LOG = LoggerFactory.getLogger(OriginRejectingFilter.class);
    private static final String HEALTH = "/actuator/health";
    private static final String HEALTH_PROBES = HEALTH + "/";

    private final ProblemWriter writer;
    private final HostPolicy hosts;

    /**
     * Creates the filter.
     *
     * @param writer writes the 403
     * @param allowedHosts host names allowed besides IP literals and {@code localhost}
     */
    public OriginRejectingFilter(ProblemWriter writer, List<String> allowedHosts) {
        this.writer = writer;
        this.hosts = new HostPolicy(allowedHosts);
    }

    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = nullToEmpty(request.getRequestURI());
        return uri.equals(HEALTH) || uri.equals(HEALTH_PROBES + "liveness") || uri.equals(HEALTH_PROBES + "readiness");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.getHeader("Origin") != null) {
            reject(request, response, "an Origin header", "Requests with an Origin header are not accepted");
        } else if (!hostsAllowed(request)) {
            reject(request, response, "a Host that is not allowed", "This Host is not accepted");
        } else {
            chain.doFilter(request, response);
        }
    }

    /**
     * Judges the Host header and the server name the container derived from it and the request line. They differ for
     * an absolute-form request line, where the container prefers the line's host; both must be allowed. An HTTP/1.0
     * request without a Host has only the server name.
     */
    private boolean hostsAllowed(HttpServletRequest request) {
        String header = request.getHeader("Host");
        return (header == null || hosts.allows(header.trim())) && hosts.allows(nullToEmpty(request.getServerName()));
    }

    private void reject(HttpServletRequest request, HttpServletResponse response, String why, String detail)
            throws IOException {
        LOG.warn("Rejected a request from {}: it has {}", request.getRemoteAddr(), why);
        writer.write(response, new Problem(ProblemType.FORBIDDEN_ORIGIN, "Forbidden origin", detail, Map.of()));
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
