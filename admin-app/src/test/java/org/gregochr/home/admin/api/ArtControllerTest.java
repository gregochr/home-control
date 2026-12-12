package org.gregochr.home.admin.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.Map;

import org.gregochr.home.admin.config.AdminApplication;
import org.gregochr.home.admin.testing.FakeService;
import org.gregochr.home.admin.testing.Pictures;
import org.gregochr.home.admin.testing.StubSourceConfig;
import org.gregochr.home.admin.testing.Wire;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The art relay on a real socket, in front of a stand-in for sonos-service: the headers of an image and of a failure,
 * with exactly one policy and one cache rule each, and what every other method and a request with an Origin get.
 * MockMvc would not reach the relay, which is a servlet of its own.
 */
@Tag("spring")
@ActiveProfiles("test")
@SpringBootTest(classes = AdminApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "server.port=0")
@Import(StubSourceConfig.class)
class ArtControllerTest {

    private static final String VERSION = "0f1e2d3c4b5a6978";
    private static final String QUERY = "?v=" + VERSION;
    private static final String SANDBOX = "default-src 'none'; sandbox";
    private static final FakeService SONOS = start();

    @LocalServerPort
    private int port;

    private static FakeService start() {
        try {
            FakeService service = new FakeService();
            service.script(request -> switch (request.path()) {
                case "/v1/rooms/lounge/art" -> FakeService.bytes(200, Map.of("Content-Type", "image/jpeg", "ETag",
                    "\"" + VERSION + "\""), Pictures.jpeg());
                case "/v1/favourites/radio_one/art" -> FakeService.bytes(200, Map.of("Content-Type", "image/png",
                    "ETag", "\"" + VERSION + "\""), Pictures.png());
                case "/v1/rooms/stale/art" -> FakeService.bytes(200, Map.of("Content-Type", "image/jpeg", "ETag",
                    "\"fedcba9876543210\"", "Cache-Control", "public, max-age=999", "X-Service-Header", "secret"),
                    Pictures.jpeg());
                default -> FakeService.status(404);
            });
            return service;
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    @DynamicPropertySource
    static void sonosIsTheStandIn(DynamicPropertyRegistry registry) {
        registry.add("admin.sonos-url", () -> SONOS.base().toString());
    }

    @AfterAll
    static void stopTheStandIn() {
        SONOS.close();
    }

    private Wire.Answer get(String target) throws IOException {
        return Wire.send(port, "GET", target, "");
    }

    @Test
    void aRoomsImageIsServedWithItsTypeLengthAndEveryHeaderOnceAndMayBeKept() throws IOException {
        Wire.Answer answer = get("/art/sonos/rooms/lounge" + QUERY);

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.body()).isEqualTo(Pictures.jpeg());
        assertThat(answer.all("Content-Type")).containsExactly("image/jpeg");
        assertThat(answer.all("Content-Length")).containsExactly(Integer.toString(Pictures.jpeg().length));
        assertThat(answer.all("Content-Security-Policy")).containsExactly(SANDBOX);
        assertThat(answer.all("Cache-Control")).containsExactly("private, max-age=86400, immutable");
        assertThat(answer.all("X-Content-Type-Options")).containsExactly("nosniff");
        assertThat(answer.all("Cross-Origin-Resource-Policy")).containsExactly("same-origin");
    }

    @Test
    void aFavouritesPngIsServedUnderItsOwnType() throws IOException {
        Wire.Answer answer = get("/art/sonos/favourites/radio_one" + QUERY);

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.body()).isEqualTo(Pictures.png());
        assertThat(answer.all("Content-Type")).containsExactly("image/png");
        assertThat(answer.all("Cache-Control")).containsExactly("private, max-age=86400, immutable");
    }

    @Test
    void anImageUnderAnotherTagIsServedWithNoStoreAndNothingTheServiceSentIsPassedOn() throws IOException {
        Wire.Answer answer = get("/art/sonos/rooms/stale" + QUERY);

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.all("Cache-Control")).containsExactly("no-store");
        assertThat(answer.all("Content-Security-Policy")).containsExactly(SANDBOX);
        assertThat(answer.headers()).doesNotContainKeys("ETag", "X-Service-Header");
    }

    @Test
    void theOtherSecurityHeadersOfThePagesStillApplyOnceToAnImage() throws IOException {
        Wire.Answer answer = get("/art/sonos/rooms/lounge" + QUERY);

        assertThat(answer.all("X-Frame-Options")).containsExactly("DENY");
        assertThat(answer.all("Referrer-Policy")).containsExactly("no-referrer");
        assertThat(answer.all("Cross-Origin-Opener-Policy")).containsExactly("same-origin");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/art/sonos/rooms/bed1?v=0f1e2d3c4b5a6978", "/art/sonos/rooms/lounge",
        "/art/sonos/rooms/lounge?v=nope", "/art/sonos/rooms/Lounge?v=0f1e2d3c4b5a6978",
        "/art/sonos/rooms/lounge?v=0f1e2d3c4b5a6978&x=1", "/art/sonos/zones/lounge?v=0f1e2d3c4b5a6978",
        "/art/sonos/rooms/?v=0f1e2d3c4b5a6978", "/art/sonos/rooms?v=0f1e2d3c4b5a6978", "/art/sonos?v=0f1e2d3c4b5a6978",
        "/art/?v=0f1e2d3c4b5a6978", "/art?v=0f1e2d3c4b5a6978", "/art/hue/rooms/lounge?v=0f1e2d3c4b5a6978",
        "/art/sonos/rooms/lounge/extra?v=0f1e2d3c4b5a6978"})
    void everyFailureIsAnEmptyNotFoundThatIsNeverStoredWithOneOfEachHeader(String target) throws IOException {
        Wire.Answer answer = get(target);

        assertThat(answer.status()).isEqualTo(404);
        assertThat(answer.body()).isEmpty();
        assertThat(answer.all("Content-Security-Policy")).containsExactly(SANDBOX);
        assertThat(answer.all("Cache-Control")).containsExactly("no-store");
        assertThat(answer.all("X-Content-Type-Options")).containsExactly("nosniff");
        assertThat(answer.all("Cross-Origin-Resource-Policy")).containsExactly("same-origin");
        assertThat(answer.headers()).doesNotContainKeys("Content-Type", "ETag");
    }

    @Test
    void aHeadAnswersAsAGetWouldWithNoBody() throws IOException {
        Wire.Answer answer = Wire.send(port, "HEAD", "/art/sonos/rooms/lounge" + QUERY, "");

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.body()).isEmpty();
        assertThat(answer.all("Content-Type")).containsExactly("image/jpeg");
        assertThat(answer.all("Cache-Control")).containsExactly("private, max-age=86400, immutable");
        assertThat(answer.all("Content-Security-Policy")).containsExactly(SANDBOX);
    }

    @ParameterizedTest
    @ValueSource(strings = {"POST", "PUT", "DELETE", "PATCH", "OPTIONS"})
    void anyOtherMethodIsAnEmptyMethodNotAllowedWithTheSameProtectiveHeaders(String method) throws IOException {
        Wire.Answer answer = Wire.send(port, method, "/art/sonos/rooms/lounge" + QUERY, "");

        assertThat(answer.status()).isEqualTo(405);
        assertThat(answer.body()).isEmpty();
        assertThat(answer.all("Allow")).containsExactly("GET, HEAD");
        assertThat(answer.all("Content-Security-Policy")).containsExactly(SANDBOX);
        assertThat(answer.all("Cache-Control")).containsExactly("no-store");
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "HEAD", "POST", "DELETE"})
    void aRequestWithAnOriginIsForbiddenBeforeTheRelayIsAsked(String method) throws IOException {
        int before = SONOS.requests().size();

        Wire.Answer answer = Wire.send(port, method, "/art/sonos/rooms/lounge" + QUERY,
            "Origin: http://evil.example\r\n");

        assertThat(answer.status()).isEqualTo(403);
        assertThat(answer.all("Content-Security-Policy")).hasSize(1);
        assertThat(answer.all("Cache-Control")).containsExactly("no-store");
        assertThat(SONOS.requests()).hasSize(before);
    }
}
