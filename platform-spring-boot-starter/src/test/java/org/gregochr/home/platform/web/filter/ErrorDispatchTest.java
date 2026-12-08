package org.gregochr.home.platform.web.filter;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import org.gregochr.home.platform.web.fixture.LampTestApplication;
import org.gregochr.home.platform.web.fixture.ManualTime;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.json.JsonMapper;

/** What the real container does with an error: it dispatches to {@code /error}, and our filters run again. */
@Tag("spring")
@SpringBootTest(classes = LampTestApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ManualTime.class)
class ErrorDispatchTest {

    @LocalServerPort
    private int port;

    private HttpResponse<String> get(String path, String... headers) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        if (headers.length > 0) {
            builder.headers(headers);
        }
        return HttpClient.newHttpClient().send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void anUnknownPathIsAProblemJson404FromTheErrorDispatch() throws Exception {
        HttpResponse<String> response = get("/v1/no-such-thing");
        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
            type -> assertThat(type).startsWith("application/problem+json"));
        assertThat(response.body()).contains("urn:home-control:problem:not-found");
    }

    @Test
    void anOriginOnAnUnknownPathIsStillForbiddenNotNotFound() throws Exception {
        HttpResponse<String> response = get("/v1/no-such-thing", "Origin", "https://evil.example");
        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.body()).contains("urn:home-control:problem:forbidden-origin");
        assertThat(response.headers().map()).doesNotContainKey("access-control-allow-origin");
    }

    @Test
    void theFiltersRunOnAsyncAndErrorDispatchesToo() {
        OriginRejectingFilter origin = new OriginRejectingFilter(new ProblemWriter(JsonMapper.builder().build()),
            List.of());
        assertThat(origin.shouldNotFilterAsyncDispatch()).isFalse();
        assertThat(origin.shouldNotFilterErrorDispatch()).isFalse();
        assertThat(new ClientIdFilter().shouldNotFilterAsyncDispatch()).isFalse();
        assertThat(new ClientIdFilter().shouldNotFilterErrorDispatch()).isFalse();
    }
}
