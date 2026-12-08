package org.gregochr.home.platform.web.filter;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.servlet.http.HttpServletRequest;

import org.gregochr.home.platform.web.fixture.LampTestApplication;
import org.gregochr.home.platform.web.fixture.ManualTime;
import org.gregochr.home.platform.web.fixture.RawHttp;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * An empty body is no body, whatever its {@code Content-Type}: against the real server, an endpoint with an optional
 * body answers 202 and one with a required body answers 400, never 415. A body that is there is untouched, and a
 * chunked body cannot be known to be empty, so it is left alone.
 */
@Tag("spring")
@SpringBootTest(classes = LampTestApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ManualTime.class)
class EmptyBodyTest {

    private static final String OPTIONAL = "/v1/lamps/desk/brighten";
    private static final String REQUIRED = "/v1/probe/echo";

    @LocalServerPort
    private int port;

    private RawHttp.Response post(String path, String contentType, String lengthOrChunked, String body)
            throws Exception {
        String head = "POST " + path + " HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\n"
            + (contentType == null ? "" : "Content-Type: " + contentType + "\r\n") + lengthOrChunked
            + "Connection: close\r\n";
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        return RawHttp.send(port, head, "Transfer-Encoding: chunked\r\n".equals(lengthOrChunked)
            ? RawHttp.chunked(bytes) : bytes);
    }

    private RawHttp.Response empty(String path, String contentType) throws Exception {
        return post(path, contentType, "Content-Length: 0\r\n", "");
    }

    @Test
    void anEmptyTextBodyToAnOptionalBodyEndpointIs202() throws Exception {
        assertThat(empty(OPTIONAL, "text/plain").status()).isEqualTo(202);
    }

    @Test
    void anEmptyJsonBodyToAnOptionalBodyEndpointIs202() throws Exception {
        assertThat(empty(OPTIONAL, "application/json").status()).isEqualTo(202);
    }

    @Test
    void anEmptyBodyWithAnyOtherTypeToAnOptionalBodyEndpointIs202() throws Exception {
        assertThat(empty(OPTIONAL, "application/x-www-form-urlencoded").status()).isEqualTo(202);
        assertThat(empty(OPTIONAL, "TEXT/PLAIN; charset=utf-8").status()).isEqualTo(202);
    }

    @Test
    void anEmptyBodyWithNoContentTypeToAnOptionalBodyEndpointIs202() throws Exception {
        assertThat(empty(OPTIONAL, null).status()).isEqualTo(202);
    }

    @Test
    void anEmptyJsonObjectIs202() throws Exception {
        assertThat(post(OPTIONAL, "application/json", "Content-Length: 2\r\n", "{}").status()).isEqualTo(202);
    }

    @Test
    void aBodyWithAnUnreadableTypeIsStill415() throws Exception {
        RawHttp.Response response = post(OPTIONAL, "text/plain", "Content-Length: 5\r\n", "hello");

        assertThat(response.status()).isEqualTo(415);
        assertThat(response.text()).contains("application/problem+json");
    }

    @Test
    void anEmptyBodyToARequiredBodyEndpointIs400NotAn415() throws Exception {
        for (String contentType : new String[] {"text/plain", "application/json", null}) {
            RawHttp.Response response = empty(REQUIRED, contentType);

            assertThat(response.status()).as("content type %s", contentType).isEqualTo(400);
            assertThat(response.text()).contains("application/problem+json")
                .contains("urn:home-control:problem:invalid-request");
        }
    }

    @Test
    void aChunkedEmptyBodyWithNoContentTypeIs202() throws Exception {
        assertThat(post(OPTIONAL, null, "Transfer-Encoding: chunked\r\n", "").status()).isEqualTo(202);
    }

    @Test
    void aChunkedEmptyBodyWithAnUnreadableTypeIsLeftAloneAnd415() throws Exception {
        assertThat(post(OPTIONAL, "text/plain", "Transfer-Encoding: chunked\r\n", "").status()).isEqualTo(415);
    }

    private static HttpServletRequest filtered(MockHttpServletRequest request) throws Exception {
        AtomicReference<HttpServletRequest> seen = new AtomicReference<>();
        new EmptyBodyFilter().doFilter(request, new MockHttpServletResponse(),
            (req, res) -> seen.set((HttpServletRequest) req));
        return seen.get();
    }

    private static MockHttpServletRequest typed(int contentLength) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/x");
        request.setContentType("text/plain");
        request.addHeader("X-Other", "kept");
        if (contentLength >= 0) {
            request.setContent(new byte[contentLength]);
        }
        return request;
    }

    @Test
    void aZeroLengthRequestReportsNoContentTypeInEveryWaySpringCanAskForIt() throws Exception {
        HttpServletRequest seen = filtered(typed(0));

        assertThat(seen.getContentType()).isNull();
        assertThat(seen.getHeader("Content-Type")).isNull();
        assertThat(seen.getHeader("content-type")).isNull();
        assertThat(Collections.list(seen.getHeaders("Content-Type"))).isEmpty();
        assertThat(Collections.list(seen.getHeaderNames())).doesNotContain("Content-Type").contains("X-Other");
    }

    @Test
    void aZeroLengthRequestKeepsItsOtherHeaders() throws Exception {
        HttpServletRequest seen = filtered(typed(0));

        assertThat(seen.getHeader("X-Other")).isEqualTo("kept");
        assertThat(Collections.list(seen.getHeaders("X-Other"))).containsExactly("kept");
    }

    @Test
    void aRequestWithABodyIsPassedOnUntouched() throws Exception {
        MockHttpServletRequest request = typed(3);

        HttpServletRequest seen = filtered(request);

        assertThat(seen).isSameAs(request);
        assertThat(seen.getContentType()).isEqualTo("text/plain");
    }

    @Test
    void aRequestWithNoDeclaredLengthIsPassedOnUntouched() throws Exception {
        MockHttpServletRequest request = typed(-1);

        assertThat(filtered(request)).isSameAs(request);
    }
}
