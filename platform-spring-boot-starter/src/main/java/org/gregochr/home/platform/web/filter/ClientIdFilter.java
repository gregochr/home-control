package org.gregochr.home.platform.web.filter;

import java.io.IOException;
import java.time.Duration;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.text.DeviceText;
import org.gregochr.home.platform.core.time.Ticker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.slf4j.event.Level;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Labels every request with its {@code X-Client-Id} and logs one line per request.
 *
 * <p>The label is {@code unknown} when the header is absent and {@code invalid} when it is not shaped like a
 * {@link ResourceKey}; it goes into the MDC as {@code client} (with the remote address as {@code remote}) for the
 * length of the request, and onto the request, where {@link #clientId} reads it for the outcome buffer. It is a
 * label for logs and for a client to pick out its own commands, <strong>never an input to authorization</strong>:
 * any client can send any value.
 *
 * <p>The log line carries the method, path, status, client, remote address and duration. A request that goes async
 * ({@code Prefer: wait}, an event stream) is logged when its async dispatch finishes, so the status is the real
 * one and the duration covers the whole wait. A request that throws is logged by the error dispatch, with the status
 * the error controller sent.
 *
 * <p>A successful (2xx or 304) {@code GET} or {@code HEAD} is logged at DEBUG, so a page that refreshes itself does
 * not flood the INFO log; every other request, every command (all {@code POST}) included, is logged at INFO.
 */
public final class ClientIdFilter extends OncePerRequestFilter {

    /** The header a client labels itself with. */
    public static final String HEADER = "X-Client-Id";

    /** The label of a request without the header. */
    public static final String UNKNOWN = "unknown";

    /** The label of a request whose header is not shaped like a {@link ResourceKey}. */
    public static final String INVALID = "invalid";

    static final String CLIENT_ATTRIBUTE = ClientIdFilter.class.getName() + ".client";
    static final String STARTED_ATTRIBUTE = ClientIdFilter.class.getName() + ".started";
    static final String REQUEST_LINE_ATTRIBUTE = ClientIdFilter.class.getName() + ".requestLine";
    static final String LOGGED_ATTRIBUTE = ClientIdFilter.class.getName() + ".logged";
    static final String MDC_CLIENT = "client";
    static final String MDC_REMOTE = "remote";

    private static final Logger LOG = LoggerFactory.getLogger(ClientIdFilter.class);
    private static final int MAX_LOGGED_PATH = 200;

    /**
     * Returns the label the filter gave a request.
     *
     * @param request a request that passed through the filter
     * @return the client's ID, {@code unknown} or {@code invalid}; {@code unknown} if the filter did not run
     */
    public static String clientId(HttpServletRequest request) {
        return request.getAttribute(CLIENT_ATTRIBUTE) instanceof String client ? client : UNKNOWN;
    }

    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    /** The error dispatch is where the status of a request that threw is decided, so it is logged there. */
    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String client = label(request.getHeader(HEADER));
        request.setAttribute(CLIENT_ATTRIBUTE, client);
        if (request.getAttribute(STARTED_ATTRIBUTE) == null) {
            request.setAttribute(STARTED_ATTRIBUTE, Ticker.system().getAsLong());
            // the error dispatch reports itself as GET /error, so the request's own line is kept for the log
            request.setAttribute(REQUEST_LINE_ATTRIBUTE, new RequestLine(request.getMethod(),
                DeviceText.sanitize(request.getRequestURI(), MAX_LOGGED_PATH)));
        }
        MDC.put(MDC_CLIENT, client);
        MDC.put(MDC_REMOTE, request.getRemoteAddr());
        boolean failed = true;
        try {
            chain.doFilter(request, response);
            failed = false;
        } finally {
            // An exception leaving the chain gets its real status (500, or 413 from the error controller) in the
            // error dispatch, which runs this filter again, so a failed pass logs nothing. Every other request is
            // logged here, once; the mark stops a sendError's error dispatch from logging it a second time.
            if (!request.isAsyncStarted() && request.getAttribute(LOGGED_ATTRIBUTE) == null
                    && (!failed || request.getDispatcherType() == DispatcherType.ERROR)) {
                request.setAttribute(LOGGED_ATTRIBUTE, Boolean.TRUE);
                logRequest(request, response.getStatus(), client);
            }
            MDC.remove(MDC_CLIENT);
            MDC.remove(MDC_REMOTE);
        }
    }

    private static String label(String header) {
        if (header == null) {
            return UNKNOWN;
        }
        return ResourceKey.isValid(header) ? header : INVALID;
    }

    /** DEBUG for a read that worked (2xx or 304), INFO for everything else. */
    static Level levelOf(String method, int status) {
        boolean read = "GET".equals(method) || "HEAD".equals(method);
        boolean worked = (status >= HttpServletResponse.SC_OK && status < HttpServletResponse.SC_MULTIPLE_CHOICES)
            || status == HttpServletResponse.SC_NOT_MODIFIED;
        return read && worked ? Level.DEBUG : Level.INFO;
    }

    private record RequestLine(String method, String path) {
    }

    /** {@code client} and {@code remote} are MDC fields already; repeating them as key-values breaks ECS output. */
    private static void logRequest(HttpServletRequest request, int status, String client) {
        long started = (Long) request.getAttribute(STARTED_ATTRIBUTE);
        long millis = Duration.ofNanos(Ticker.system().getAsLong() - started).toMillis();
        RequestLine line = (RequestLine) request.getAttribute(REQUEST_LINE_ATTRIBUTE);
        LOG.atLevel(levelOf(line.method(), status)).addKeyValue("method", line.method())
            .addKeyValue("path", line.path()).addKeyValue("status", status).addKeyValue("durationMs", millis)
            .log("{} {} {} client={} remote={} {} ms", line.method(), line.path(), status, client,
                request.getRemoteAddr(), millis);
    }
}
