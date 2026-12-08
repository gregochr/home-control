package org.gregochr.home.platform.web.filter;

import java.io.IOException;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Makes an empty body mean no body, whatever its {@code Content-Type} (docs/PLAN.md section 3.1). Spring's body
 * reader treats a body as absent only when the request has no content type too, so an empty {@code text/plain} body
 * on an endpoint with an optional body would be 415. A request that declares {@code Content-Length: 0} is passed on
 * reporting no {@code Content-Type}, so an optional body is null and a required one is the usual 400.
 *
 * <p>A chunked request cannot be known to be empty without reading it, so it is left alone, as is every request
 * with a body.
 */
public final class EmptyBodyFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.getContentLengthLong() == 0) {
            chain.doFilter(new WithoutContentType(request), response);
        } else {
            chain.doFilter(request, response);
        }
    }

    /** The request, reporting no {@code Content-Type} in any of the ways Spring can ask for it. */
    private static final class WithoutContentType extends HttpServletRequestWrapper {

        WithoutContentType(HttpServletRequest request) {
            super(request);
        }

        @Override
        public String getContentType() {
            return null;
        }

        @Override
        public String getHeader(String name) {
            return isContentType(name) ? null : super.getHeader(name);
        }

        @Override
        public Enumeration<String> getHeaders(String name) {
            return isContentType(name) ? Collections.emptyEnumeration() : super.getHeaders(name);
        }

        @Override
        public Enumeration<String> getHeaderNames() {
            List<String> names = Collections.list(super.getHeaderNames()).stream()
                .filter(name -> !isContentType(name)).toList();
            return Collections.enumeration(names);
        }

        private static boolean isContentType(String name) {
            return HttpHeaders.CONTENT_TYPE.equalsIgnoreCase(name);
        }
    }
}
