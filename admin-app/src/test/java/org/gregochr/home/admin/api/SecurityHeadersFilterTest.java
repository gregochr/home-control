package org.gregochr.home.admin.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.servlet.ServletException;
import org.gregochr.home.admin.view.SecurityHeaders;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** The filter's own rules: it filters async and error dispatches too, and sets every header before the chain. */
class SecurityHeadersFilterTest {

    private final SecurityHeadersFilter filter = new SecurityHeadersFilter();

    @Test
    void itFiltersAsyncAndErrorDispatchesToo() {
        assertThat(filter.shouldNotFilterAsyncDispatch()).isFalse();
        assertThat(filter.shouldNotFilterErrorDispatch()).isFalse();
    }

    @Test
    void theHeadersAreOnTheResponseBeforeTheChainRuns() throws ServletException, IOException {
        MockHttpServletResponse response = new MockHttpServletResponse();
        List<Map<String, String>> seen = new ArrayList<>();

        filter.doFilter(new MockHttpServletRequest("GET", "/static/missing.css"), response, (req, res) -> {
            Map<String, String> headers = new LinkedHashMap<>();
            for (String name : SecurityHeaders.headers().keySet()) {
                headers.put(name, ((MockHttpServletResponse) res).getHeader(name));
            }
            seen.add(headers);
        });

        assertThat(seen).containsExactly(SecurityHeaders.headers());
    }

    @Test
    void aCacheRuleTheHandlerSetsReplacesNoStore() throws ServletException, IOException {
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(new MockHttpServletRequest("GET", "/static/admin.css"), response,
            (req, res) -> ((MockHttpServletResponse) res).setHeader("Cache-Control", "no-cache"));

        assertThat(response.getHeaders("Cache-Control")).containsExactly("no-cache");
    }
}
