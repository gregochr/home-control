package org.gregochr.home.admin.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.concurrent.CancellationException;

import ch.qos.logback.classic.Level;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;

import org.gregochr.home.admin.client.ArtRelay;
import org.gregochr.home.admin.testing.LogCapture;
import org.gregochr.home.admin.testing.Pictures;
import org.gregochr.home.platform.core.media.ImageType;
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
    void aClientThatWentAwayMidWriteIsALoggedFixedReasonAndNothingEscapes() throws Exception {
        byte[] jpeg = Pictures.jpeg();
        ArtServlet servlet = new ArtServlet((path, query) -> new ArtRelay.Answer.Image(ImageType.JPEG, jpeg, true));
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/art/sonos/rooms/lounge");
        request.setPathInfo("/sonos/rooms/lounge");
        request.setQueryString("v=0f1e2d3c4b5a6978");
        MockHttpServletResponse real = new MockHttpServletResponse();
        HttpServletResponse response = new HttpServletResponseWrapper(real) {
            @Override
            public ServletOutputStream getOutputStream() throws IOException {
                throw new IOException("broken pipe for /art/sonos/rooms/lounge?v=0f1e2d3c4b5a6978");
            }
        };

        try (LogCapture logs = new LogCapture(ArtServlet.class.getName(), Level.DEBUG)) {
            servlet.service(request, response);

            assertThat(logs.events()).singleElement().satisfies(event -> {
                assertThat(event.getLevel()).isEqualTo(Level.DEBUG);
                assertThat(event.getFormattedMessage()).isEqualTo("Art not written: the client went away");
                assertThat(event.getThrowableProxy()).isNull();
            });
        }
        assertThat(real.getStatus()).isEqualTo(200);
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
