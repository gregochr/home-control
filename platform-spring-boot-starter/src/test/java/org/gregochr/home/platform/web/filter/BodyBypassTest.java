package org.gregochr.home.platform.web.filter;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;

import org.gregochr.home.platform.web.fixture.LampTestApplication;
import org.gregochr.home.platform.web.fixture.ManualTime;
import org.gregochr.home.platform.web.fixture.RawHttp;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

/**
 * Bodies the counting wrapper must still bound: a chunked multipart or form body is never parsed by the container
 * from its own stream, and a chunked form PUT that Spring's form filter reads is 413.
 */
@Tag("spring")
@SpringBootTest(classes = LampTestApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ManualTime.class)
class BodyBypassTest {

    private static final String PROBLEM_JSON = "application/problem+json";

    @LocalServerPort
    private int port;

    private RawHttp.Response chunked(String method, String path, String contentType, String body) throws Exception {
        String head = method + " " + path + " HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\nContent-Type: "
            + contentType + "\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n";
        return RawHttp.send(port, head, RawHttp.chunked(body.getBytes(StandardCharsets.UTF_8)));
    }

    private static String multipart(int bytes) {
        return "--b\r\nContent-Disposition: form-data; name=\"f\"\r\n\r\n" + "x".repeat(bytes) + "\r\n--b--\r\n";
    }

    private static String form(int bytes) {
        return "a=" + "x".repeat(bytes);
    }

    @Test
    void aChunkedMultipartBodyToACommandEndpointIsRefused() throws Exception {
        RawHttp.Response response = chunked("POST", "/v1/lamps/desk/brighten", "multipart/form-data; boundary=b",
            multipart(20000));
        assertThat(response.status()).isIn(413, 415);
        assertThat(response.text()).contains(PROBLEM_JSON).contains("urn:home-control:problem:");
    }

    @Test
    void aChunkedMultipartBodyToAnUnmappedPathIsRefusedAsAProblem() throws Exception {
        RawHttp.Response response = chunked("POST", "/v1/nothing-here", "multipart/form-data; boundary=b",
            multipart(20000));
        assertThat(response.status()).isIn(404, 413, 415);
        assertThat(response.text()).contains(PROBLEM_JSON);
    }

    @Test
    void aChunkedUrlencodedFormToACommandEndpointIsRefused() throws Exception {
        RawHttp.Response response = chunked("POST", "/v1/lamps/desk/brighten", "application/x-www-form-urlencoded",
            form(20000));
        assertThat(response.status()).isIn(413, 415);
        assertThat(response.text()).contains(PROBLEM_JSON);
    }

    @Test
    void aChunkedFormPutReadByTheFormFilterIs413() throws Exception {
        RawHttp.Response response = chunked("PUT", "/v1/state", "application/x-www-form-urlencoded", form(20000));
        assertThat(response.status()).isEqualTo(413);
        assertThat(response.text()).contains(PROBLEM_JSON).contains("urn:home-control:problem:payload-too-large");
    }

    @Test
    void aSmallChunkedFormPutIsNotTooLarge() throws Exception {
        RawHttp.Response response = chunked("PUT", "/v1/state", "application/x-www-form-urlencoded", form(100));
        assertThat(response.status()).isEqualTo(405);
    }
}
