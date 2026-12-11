package org.gregochr.home.admin.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;

import jakarta.servlet.ServletException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** The filter's own rules: it filters async and error dispatches too, and never leaves a response uncached-able. */
class SecurityHeadersFilterTest {

    private final SecurityHeadersFilter filter = new SecurityHeadersFilter();

    @Test
    void itFiltersAsyncAndErrorDispatchesToo() {
        assertThat(filter.shouldNotFilterAsyncDispatch()).isFalse();
        assertThat(filter.shouldNotFilterErrorDispatch()).isFalse();
    }

    @Test
    void aResponseThatSetNoCacheRuleGetsNoStore() throws ServletException, IOException {
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(new MockHttpServletRequest("GET", "/static/missing.css"), response, new MockFilterChain());

        assertThat(response.getHeaders("Cache-Control")).containsExactly("no-store");
    }

    @Test
    void aCacheRuleTheHandlerSetIsKept() throws ServletException, IOException {
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/static/admin.css");

        filter.doFilter(request, response, (req, res) -> ((MockHttpServletResponse) res)
            .setHeader("Cache-Control", "no-cache"));

        assertThat(response.getHeaders("Cache-Control")).containsExactly("no-cache");
    }
}
