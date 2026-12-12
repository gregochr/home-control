package org.gregochr.home.admin.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CancellationException;

import org.gregochr.home.admin.client.ArtRelay;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** What the servlet does when the relay it asks throws, which the relay itself never does. */
class ArtServletTest {

    @Test
    void anExceptionFromTheRelayIsAnEmptyNotFoundWithTheArtHeadersAndNeverEscapes() throws Exception {
        ArtServlet servlet = new ArtServlet((path, query) -> {
            throw new CancellationException("cancelled");
        });
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/art/sonos/rooms/lounge");
        request.setPathInfo("/sonos/rooms/lounge");
        request.setQueryString("v=0f1e2d3c4b5a6978");
        MockHttpServletResponse response = new MockHttpServletResponse();

        servlet.service(request, response);

        assertThat(response.getStatus()).isEqualTo(404);
        assertThat(response.getContentAsByteArray()).isEmpty();
        assertThat(response.getHeaders("Content-Security-Policy")).containsExactly("default-src 'none'; sandbox");
        assertThat(response.getHeaders("Cache-Control")).containsExactly("no-store");
        assertThat(response.getErrorMessage()).as("sendError would make an error page").isNull();
    }

    @Test
    void theServletPassesThePathAndTheQueryToTheRelay() throws Exception {
        String[] seen = new String[2];
        ArtServlet servlet = new ArtServlet((path, query) -> {
            seen[0] = path;
            seen[1] = query;
            return new ArtRelay.Answer.NotFound();
        });
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/art/sonos/rooms/lounge");
        request.setPathInfo("/sonos/rooms/lounge");
        request.setQueryString("v=0f1e2d3c4b5a6978");

        servlet.service(request, new MockHttpServletResponse());

        assertThat(seen).containsExactly("/sonos/rooms/lounge", "v=0f1e2d3c4b5a6978");
    }
}
