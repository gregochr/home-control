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
        SecurityHeaders.headers().forEach(response::setHeader);
        chain.doFilter(request, response);
    }
}
