package org.gregochr.home.sonos.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.config.ApiStubs;
import org.gregochr.home.sonos.config.SonosServiceApplication;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

/**
 * The protective headers on a real socket, where the container decodes the path and strips path parameters as it
 * does for any client: a path the controller answers must never miss the headers because it is spelled another way
 * (a {@code ;x=1} parameter, a percent-encoded letter).
 */
@Tag("spring")
@SpringBootTest(classes = SonosServiceApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(ApiStubs.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_CLASS)
class ArtHeadersOnTheWireTest {

    @LocalServerPort
    private int port;

    @ParameterizedTest
    @ValueSource(strings = {
        "/v1/rooms/room_1/art",
        "/v1/rooms/room_1/art;x=1",
        "/v1/rooms/room_1;x=1/art",
        "/v1/%72ooms/room_1/art",
        "/v1/rooms/%72oom_1/art",
        "/v1/rooms/room_1/%61rt",
        "/v1/rooms/room_1/art;x=1;y=2",
        "/v1/favourites/radio_one/art",
        "/v1/favourites/radio_one/art;x=1",
        "/v1/%66avourites/radio_one/art",
        "/v1/favourites/radio_one/%61rt;x=1",
        "/v1/rooms/unknown_room/art;x=1",
    })
    void everyWayOfSpellingAnArtPathGetsAllThreeHeadersWhateverTheStatus(String path) throws Exception {
        HttpResponse<String> response = get(path);

        assertThat(response.statusCode()).isIn(404, 503);
        assertThat(response.headers().firstValue("Cross-Origin-Resource-Policy")).hasValue("same-origin");
        assertThat(response.headers().firstValue("X-Content-Type-Options")).hasValue("nosniff");
        assertThat(response.headers().firstValue("Content-Security-Policy")).hasValue("default-src 'none'; sandbox");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/v1/rooms/room_1/art;x=1", "/v1/%72ooms/room_1/art", "/v1/favourites/radio_one/art;x=1"})
    void aResponseTheControllerNeverGivesGetsTheHeadersFromTheFilterAlone(String path) throws Exception {
        HttpClient client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build();
        URI uri = URI.create("http://127.0.0.1:" + port + path);

        HttpResponse<String> wrongMethod = client.send(HttpRequest.newBuilder(uri).timeout(TestPatience.SOCKET)
            .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        HttpResponse<String> withOrigin = client.send(HttpRequest.newBuilder(uri).timeout(TestPatience.SOCKET)
            .header("Origin", "http://192.0.2.7").GET().build(), HttpResponse.BodyHandlers.ofString());

        assertThat(wrongMethod.statusCode()).isEqualTo(405);
        assertThat(withOrigin.statusCode()).isEqualTo(403);
        for (HttpResponse<String> response : List.of(wrongMethod, withOrigin)) {
            assertThat(response.headers().firstValue("Cross-Origin-Resource-Policy")).hasValue("same-origin");
            assertThat(response.headers().firstValue("X-Content-Type-Options")).hasValue("nosniff");
            assertThat(response.headers().firstValue("Content-Security-Policy"))
                .hasValue("default-src 'none'; sandbox");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"/v1/state", "/v1/rooms/room_1/art/extra", "/v1/rooms/art"})
    void anythingElseGetsNoArtHeaders(String path) throws Exception {
        HttpResponse<String> response = get(path);

        assertThat(response.headers().firstValue("Cross-Origin-Resource-Policy")).isEmpty();
        assertThat(response.headers().firstValue("Content-Security-Policy")).isEmpty();
    }

    private HttpResponse<String> get(String path) throws IOException, InterruptedException {
        HttpClient client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build();
        return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(TestPatience.SOCKET)
            .GET().build(),
            HttpResponse.BodyHandlers.ofString());
    }
}
