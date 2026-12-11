package org.gregochr.home.admin.api;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.gregochr.home.admin.view.SecurityHeaders;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Sets the security headers on every response, before the chain runs, so the starter's own 403, 404 and 405 and the
 * error dispatch carry them too. It is registered at the highest precedence for every dispatch type. What the headers
 * are is {@link SecurityHeaders}' to say.
 */
public final class SecurityHeadersFilter extends OncePerRequestFilter {

    private static final String CACHE_CONTROL = "Cache-Control";
    private static final String NO_STORE = "no-store";

    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        SecurityHeaders.forPath(request.getRequestURI()).forEach(response::setHeader);
        chain.doFilter(request, response);
        // A static file that is missing never reaches the resource handler's cache rule, so nothing set one.
        if (!response.containsHeader(CACHE_CONTROL)) {
            response.setHeader(CACHE_CONTROL, NO_STORE);
        }
    }
}
