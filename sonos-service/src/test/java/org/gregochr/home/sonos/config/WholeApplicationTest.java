package org.gregochr.home.sonos.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.BindException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.liveness.Halter;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.web.HomePlatformWebAutoConfiguration;
import org.gregochr.home.sonos.command.SonosCommands;
import org.gregochr.home.sonos.command.TransportSpec;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.RawHttp;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.gregochr.home.sonos.testing.ZoneXml;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;
import org.gregochr.home.sonos.upnp.link.LinkClocks;
import org.gregochr.home.sonos.upnp.link.LinkSettings;
import org.gregochr.home.sonos.upnp.link.SsdpChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;

/**
 * The whole service against a fake speaker over loopback: it finds the speaker through the seed, subscribes, hears a
 * NOTIFY and shows it in {@code /v1/state}, runs a command through to a SOAP call, and unsubscribes on shutdown.
 */
@Tag("spring")
class WholeApplicationTest {

    private static final Map<EventService, String> PATHS = Map.of(
        EventService.AV_TRANSPORT, "/MediaRenderer/AVTransport/Event",
        EventService.RENDERING_CONTROL, "/MediaRenderer/RenderingControl/Event",
        EventService.ZONE_GROUP_TOPOLOGY, "/ZoneGroupTopology/Event",
        EventService.CONTENT_DIRECTORY, "/MediaServer/ContentDirectory/Event");

    private static FakeSpeaker speaker;
    private ConfigurableApplicationContext context;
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
        speaker.answer("Pause", Fixtures.text("soap/pause-response.xml"));
        PATHS.forEach((service, path) -> {
            speaker.always(FakeSpeaker.subscribe(path), new Answer(200, "", Map.of("SID", "uuid:SID-" + service,
                "TIMEOUT", "Second-1800", "Connection", "close")));
            speaker.always(FakeSpeaker.unsubscribe(path), new Answer(200, ""));
        });
        context = new SpringApplicationBuilder(SonosServiceApplication.class, Seeded.class)
            .profiles("test").web(WebApplicationType.SERVLET)
            .run("--server.port=0", "--server.address=127.0.0.1");
    }

    @AfterEach
    void stop() {
        if (context != null) {
            context.close();
        }
        speaker.close();
    }

    private String get(String path) throws Exception {
        int port = ((WebServerApplicationContext) context).getWebServer().getPort();
        // A hang guard: without a request limit a request that is never answered would block the test inside
        // Eventually, which can only stop between checks. The timeout fails the test; it is never retried.
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .timeout(TestPatience.NETWORK).build(), HttpResponse.BodyHandlers.ofString()).body();
    }

    private boolean subscribedTo(EventService service) {
        return speaker.requests().stream().anyMatch(request -> request.method().equals("SUBSCRIBE")
            && request.path().equals(PATHS.get(service)));
    }

    private String callbackOf(EventService service) {
        String callback = speaker.requests().stream().filter(request -> request.method().equals("SUBSCRIBE")
            && request.path().equals(PATHS.get(service))).findFirst().orElseThrow().headers().get("callback");
        return callback.substring(1, callback.length() - 1);
    }

    private int notify(EventService service, String body) {
        URI callback = URI.create(callbackOf(service));
        try (RawHttp raw = new RawHttp(callback.getPort())) {
            return raw.send(RawHttp.request("NOTIFY", callback.getPath(), "Host: " + callback.getAuthority(),
                "NT: upnp:event", "NTS: upnp:propchange", "SID: uuid:SID-" + service, "SEQ: 0",
                "Content-Length: " + body.length()) + body).status();
        }
    }

    @Test
    void theServiceFindsTheSpeakerSubscribesAndShowsWhatTheSpeakerSends() throws Exception {
        Eventually.await("the room", () -> safeGet("/v1/catalogue").contains("\"key\":\"lounge\""));
        Eventually.await("the subscription", () -> subscribedTo(EventService.AV_TRANSPORT));
        Eventually.await("the first read", () -> safeGet("/v1/state").contains("\"playback\":\"PAUSED\""));

        int status = notify(EventService.AV_TRANSPORT, Fixtures.text("propertyset/propertyset-lastchange.xml"));

        assertThat(status).isEqualTo(200);
        Eventually.await("the state", () -> safeGet("/v1/state").contains("\"playback\":\"PLAYING\""));
    }

    /** A deadline of the link and one of a command are compared, so they must be on the one ticker instance. */
    /**
     * On macOS a socket bound to {@code 127.0.0.1} may share a port with one bound to the wildcard, and a connection
     * to {@code 127.0.0.1:port} goes to the more specific one. A service started on port 0 without an address takes
     * the wildcard, so another process's loopback listener (another test JVM, say) could be given the same port
     * number and silently receive this test's requests, which then never get an answer. Binding the service to
     * loopback makes the kernel see the clash.
     */
    @Test
    void theServiceListensOnLoopbackSoNoOtherListenerCanTakeItsPort() throws Exception {
        int port = ((WebServerApplicationContext) context).getWebServer().getPort();

        assertThatThrownBy(() -> new ServerSocket(port, 1, InetAddress.getLoopbackAddress()).close())
            .isInstanceOf(BindException.class);
    }

    @Test
    void theLinkIsOnTheSameTickerInstanceAsThePlatformsDeadlines() {
        LongSupplier platform = context.getBean(HomePlatformWebAutoConfiguration.TICKER, LongSupplier.class);

        assertThat(context.getBean(LinkClocks.class).ticker()).isSameAs(platform);
    }

    @Test
    void aCommandRunsThroughToTheSpeakerAndShutdownUnsubscribes() throws Exception {
        Eventually.await("the room", () -> safeGet("/v1/catalogue").contains("\"key\":\"lounge\""));
        Eventually.await("the room online", () -> safeGet("/v1/rooms/lounge").contains("\"online\":true"));
        int port = ((WebServerApplicationContext) context).getWebServer().getPort();
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(
            URI.create("http://127.0.0.1:" + port + "/v1/rooms/lounge/pause"))
            .timeout(TestPatience.NETWORK).POST(HttpRequest.BodyPublishers.noBody()).build(),
            HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(202);
        Eventually.await("the pause", () -> speaker.requests().stream()
            .anyMatch(request -> request.soapAction() != null && request.soapAction().contains("#Pause")));

        Eventually.await("every subscription", () -> PATHS.keySet().stream().allMatch(this::subscribedTo));
        context.close();

        assertThat(speaker.requests()).extracting(FakeSpeaker.Recorded::method).contains("UNSUBSCRIBE");
    }

    @Test
    void theQueuesStopTakingCommandsBeforeTheUnsubscribesAreSent() throws Exception {
        Eventually.await("every subscription", () -> PATHS.keySet().stream().allMatch(this::subscribedTo));
        SonosCommands commands = context.getBean(SonosCommands.class);
        CountDownLatch gate = speaker.gate();
        speaker.always(FakeSpeaker.unsubscribe(PATHS.get(EventService.AV_TRANSPORT)),
            new FakeSpeaker.Held(gate, new Answer(200, "")));
        Thread closing = Thread.ofVirtual().start(context::close);

        Eventually.await("the unsubscribe", () -> speaker.requests().stream()
            .anyMatch(request -> request.method().equals("UNSUBSCRIBE")));

        assertThatThrownBy(() -> commands.transport("lounge", TransportSpec.Action.PAUSE, "test"))
            .isInstanceOf(CommandRejectedException.class)
            .satisfies(e -> assertThat(((CommandRejectedException) e).problem().type())
                .isEqualTo(ProblemType.SHUTTING_DOWN));
        gate.countDown();
        closing.join(Duration.ofSeconds(TestPatience.SECONDS));
    }

    /** A GET for a condition: a failure, a request timeout included, fails the test with its cause. */
    private String safeGet(String path) {
        try {
            return get(path);
        } catch (Exception e) {
            throw new IllegalStateException("GET " + path + " failed", e);
        }
    }
}
