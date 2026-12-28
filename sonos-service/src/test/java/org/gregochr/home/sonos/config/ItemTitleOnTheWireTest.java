package org.gregochr.home.sonos.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.liveness.Halter;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.testing.DiscoveryIdle;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.gregochr.home.sonos.testing.SoapMetadata;
import org.gregochr.home.sonos.testing.ZoneXml;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;
import org.gregochr.home.sonos.upnp.link.LinkSettings;
import org.gregochr.home.sonos.upnp.link.SonosLink;
import org.gregochr.home.sonos.upnp.link.SsdpChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;

/**
 * A caller's title from the HTTP body to the SOAP request that leaves for the speaker: whatever a client sends, both
 * documents stay well formed and the title arrives as sent, less only what XML or a speaker cannot take.
 */
@Tag("spring")
class ItemTitleOnTheWireTest {

    private static final String HOSTILE = "Tom & \"Jerry\" <b>'s</b> ]]> \uD83C\uDFA7";
    private static final String STATION =
        "{\"provider\":\"global-player\",\"type\":\"station\",\"id\":\"global_svc_901\"}";
    private static final String ALBUM = "{\"provider\":\"apple-music\",\"type\":\"album\",\"id\":\"1234567890\"}";

    private static FakeSpeaker speaker;
    private ConfigurableApplicationContext context;
    private SonosLink link;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(TestPatience.SOCKET).build();

    /** Wiring for a speaker that is reached through the seed, on the one port the fake listens on. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Seeded {

        @Bean
        LinkSettings seeded() {
            return TestNetwork.settings(List.of(speaker.address()));
        }

        @Bean
        SpeakerEndpointPolicy loopbackFake() {
            int port = speaker.address().getPort();
            return address -> address.getPort() == port;
        }

        @Bean
        Halter halter() {
            return TestNetwork.HALTS::add;
        }

        @Bean
        SsdpChannel quietSsdp() {
            return new TestNetwork.SilentChannel();
        }
    }

    @BeforeEach
    void start() {
        speaker = FakeSpeaker.start();
        speaker.answer("GetHouseholdID", SoapAnswers.response("GetHouseholdID", "DeviceProperties",
            "<CurrentHouseholdID>" + FakeIds.HOUSEHOLD_1 + "</CurrentHouseholdID>"));
        speaker.answer("GetZoneGroupState", ZoneXml.answer(Map.of(1, speaker.address().getPort()), 1));
        speaker.answer(FakeSpeaker.get("/xml/device_description.xml"), Fixtures.text("device-description.xml"));
        speaker.answer("GetTransportInfo", SoapAnswers.response("GetTransportInfo", "AVTransport",
            "<CurrentTransportState>PAUSED_PLAYBACK</CurrentTransportState>"
                + "<CurrentTransportStatus>OK</CurrentTransportStatus><CurrentSpeed>1</CurrentSpeed>"));
        speaker.answer("GetVolume", Fixtures.text("soap/volume.xml"));
        speaker.answer("GetMute", Fixtures.text("soap/mute.xml"));
        speaker.answer("GetOutputFixed", Fixtures.text("soap/output-fixed.xml"));
        speaker.answer("GetMediaInfo", Fixtures.text("soap/media-info.xml"));
        speaker.answer("GetPositionInfo", Fixtures.text("soap/position-info.xml"));
        speaker.always("SetAVTransportURI", new Answer(200, Fixtures.text("soap/set-av-transport-uri-response.xml")));
        speaker.always("Play", new Answer(200, Fixtures.text("soap/play-response.xml")));
        speaker.answer("Seek", Fixtures.text("soap/seek-response.xml"));
        speaker.answer("AddURIToQueue", SoapAnswers.response("AddURIToQueue", "AVTransport",
            "<FirstTrackNumberEnqueued>1</FirstTrackNumberEnqueued><NumTracksAdded>1</NumTracksAdded>"));
        for (EventService service : EventService.values()) {
            String path = switch (service) {
                case AV_TRANSPORT -> "/MediaRenderer/AVTransport/Event";
                case RENDERING_CONTROL -> "/MediaRenderer/RenderingControl/Event";
                case ZONE_GROUP_TOPOLOGY -> "/ZoneGroupTopology/Event";
                case CONTENT_DIRECTORY -> "/MediaServer/ContentDirectory/Event";
            };
            speaker.always(FakeSpeaker.subscribe(path), new Answer(200, "", Map.of("SID", "uuid:SID-" + service,
                "TIMEOUT", "Second-1800", "Connection", "close")));
            speaker.always(FakeSpeaker.unsubscribe(path), new Answer(200, ""));
        }
        context = new SpringApplicationBuilder(SonosServiceApplication.class, Seeded.class)
            .profiles("test").web(WebApplicationType.SERVLET)
            .run("--server.port=0");
        link = context.getBean(SonosLink.class);
        Eventually.await("the room", () -> exchange("/v1/catalogue", null).body().contains("\"key\":\"lounge\""));
        Eventually.await("the room online",
            () -> exchange("/v1/rooms/lounge", null).body().contains("\"online\":true"));
    }

    @AfterEach
    void stop() {
        if (context != null) {
            context.close();
        }
        DiscoveryIdle.await(link);
        speaker.close();
    }

    /** A GET, or a POST of the body. */
    private HttpResponse<String> exchange(String path, String body) {
        int port = ((WebServerApplicationContext) context).getWebServer().getPort();
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .timeout(TestPatience.NETWORK);
        if (body != null) {
            request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        }
        try {
            return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static String jsonString(String text) {
        StringBuilder json = new StringBuilder("\"");
        text.chars().forEach(each -> {
            if (each == '"' || each == '\\') {
                json.append('\\').append((char) each);
            } else if (each >= 0x20 && each < 0x7F) {
                json.append((char) each);
            } else {
                json.append(String.format("\\u%04x", each));
            }
        });
        return json.append('"').toString();
    }

    private int play(String item, String title) {
        return exchange("/v1/rooms/lounge/item", "{\"item\":" + item + ",\"title\":" + jsonString(title) + "}")
            .statusCode();
    }

    /** The dc:title of the metadata that left in an action's argument. */
    private String titleSent(String action, String argument) {
        Eventually.await("the " + action, () -> speaker.requests().stream()
            .anyMatch(request -> request.soapAction() != null && request.soapAction().contains("#" + action)));
        Eventually.await("the play", () -> speaker.requests().stream()
            .anyMatch(request -> request.soapAction() != null && request.soapAction().contains("#Play")));
        return speaker.requests().stream()
            .filter(request -> request.soapAction() != null && request.soapAction().contains("#" + action))
            .map(request -> SoapMetadata.title(request.body(), argument)).findFirst().orElseThrow();
    }

    static Stream<Arguments> titles() {
        String a199 = "a".repeat(199);
        return Stream.of(Arguments.of(HOSTILE, HOSTILE),
            Arguments.of("a\u0007b\uD800c\uFFFEd$(custom:x)e\u202Ef", "abcdcustom:x)ef"),
            Arguments.of(a199 + "\uD83C\uDFA7", a199 + "\uD83C\uDFA7"),
            Arguments.of(a199 + "a\uD83C\uDFA7", a199 + "a"));
    }

    @ParameterizedTest
    @MethodSource("titles")
    void aStationPlayedDirectlyIsGivenTheTitle(String sent, String expected) {
        assertThat(play(STATION, sent)).isEqualTo(202);

        assertThat(titleSent("SetAVTransportURI", "CurrentURIMetaData")).isEqualTo(expected);
    }

    @ParameterizedTest
    @MethodSource("titles")
    void anAppleItemIsGivenTheTitle(String sent, String expected) {
        assertThat(play(ALBUM, sent)).isEqualTo(202);

        assertThat(titleSent("AddURIToQueue", "EnqueuedURIMetaData")).isEqualTo(expected);
    }

    @Test
    void aTitleOfOnlyWhatIsRemovedIsRefusedAndNothingIsSent() {
        HttpResponse<String> answer = exchange("/v1/rooms/lounge/item",
            "{\"item\":" + STATION + ",\"title\":" + jsonString("\u0007\u202E$(") + "}");

        assertThat(answer.statusCode()).isEqualTo(400);
        assertThat(answer.body()).contains("urn:home-control:problem:invalid-request", "title must not be blank");
        assertThat(speaker.requests()).extracting(FakeSpeaker.Recorded::soapAction)
            .noneMatch(action -> action != null && action.contains("#SetAVTransportURI"));
    }
}
