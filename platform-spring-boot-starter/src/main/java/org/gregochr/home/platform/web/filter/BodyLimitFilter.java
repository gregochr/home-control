package org.gregochr.home.platform.web.filter;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;

import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.web.problem.BodyLimitExceededException;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Bounds request bodies to {@value #LIMIT_BYTES} bytes (docs/PLAN.md section 3.1). A {@code Content-Length} over
 * the limit is 413 {@code payload-too-large} at once, without reading the body. Any other body (a chunked one, or
 * one that lies about its length) is counted as it is read, and the read that crosses the limit fails with
 * {@code BodyLimitExceededException}, which the problem advice turns into the same 413.
 */
public final class BodyLimitFilter extends OncePerRequestFilter {

    /** The largest request body accepted, in bytes: 16 KB; it lives with the exception the advice maps. */
    private static final long LIMIT_BYTES = BodyLimitExceededException.LIMIT_BYTES;

    private final ProblemWriter writer;

    /**
     * Creates the filter.
     *
     * @param writer writes the 413 for a declared length over the limit
     */
    public BodyLimitFilter(ProblemWriter writer) {
        this.writer = writer;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.getContentLengthLong() > LIMIT_BYTES) {
            writer.write(response, new Problem(ProblemType.PAYLOAD_TOO_LARGE, "Payload too large",
                "The request body is over " + LIMIT_BYTES + " bytes", Map.of()));
        } else {
            chain.doFilter(new CountingRequest(request), response);
        }
    }

    /** The request, with a body that counts what is read from it. */
    private static final class CountingRequest extends HttpServletRequestWrapper {

        private ServletInputStream counting;

        CountingRequest(HttpServletRequest request) {
            super(request);
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            if (counting == null) {
                counting = new CountingServletInputStream(super.getInputStream(), LIMIT_BYTES);
            }
            return counting;
        }

        @Override
        public BufferedReader getReader() throws IOException {
            String encoding = getCharacterEncoding();
            Charset charset = encoding == null ? StandardCharsets.UTF_8 : Charset.forName(encoding);
            return new BufferedReader(new InputStreamReader(getInputStream(), charset));
        }
    }
}
