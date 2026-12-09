package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.BadReason;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Reason;
import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSpeaker.Reset;
import org.gregochr.home.sonos.testing.FakeSpeaker.Stall;
import org.gregochr.home.sonos.testing.Fixtures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SpeakerClientTest {

    private static final long BIG = 1_000_000;
    private static final Duration SHORT = Duration.ofMillis(300);
    private static final List<SoapArg> INSTANCE = List.of(new SoapArg("InstanceID", "0"));

    private final Clock clock = Clock.systemUTC();
    private final LongSupplier ticker = Ticker.system();
    private FakeSpeaker speaker;

    @BeforeEach
    void startSpeaker() {
        speaker = FakeSpeaker.start();
    }

    @AfterEach
    void stopSpeaker() {
        speaker.close();
    }

    private SpeakerClient client(Duration callTimeout, long maxBody) {
        return new SpeakerClient(clock, ticker, TestPatience.NETWORK, callTimeout, maxBody);
    }

    private Deadline later() {
        return Deadline.after(ticker, TestPatience.NETWORK);
    }

    private CallResult<Map<String, String>> soap(SpeakerClient client, Action action, Deadline deadline) {
        return client.soap(speaker.address(), action, INSTANCE, deadline);
    }

    @Test
    void aSuccessfulCallSendsTheEnvelopeWithItsHeadersAndGivesTheArguments() throws Exception {
        speaker.answer("GetTransportInfo", Fixtures.text("soap/transport-info.xml"));
        try (SpeakerClient client = client(TestPatience.NETWORK, BIG)) {
            CallResult<Map<String, String>> result = soap(client, Action.GET_TRANSPORT_INFO, later());

            assertThat(result).isInstanceOf(CallResult.Ok.class);
            assertThat(((CallResult.Ok<Map<String, String>>) result).value())
                .containsEntry("CurrentTransportState", "PLAYING");
        }
        FakeSpeaker.Recorded request = speaker.awaitRequest();
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.path()).isEqualTo("/MediaRenderer/AVTransport/Control");
        assertThat(request.soapAction()).isEqualTo("\"urn:schemas-upnp-org:service:AVTransport:1#GetTransportInfo\"");
        assertThat(request.body()).isEqualTo(SoapEnvelopeWriter.write(Action.GET_TRANSPORT_INFO, INSTANCE));
    }

    @Test
    void aGetReturnsTheBodyAndAnythingButOkIsABadAnswer() throws Exception {
        speaker.answer(FakeSpeaker.get("/xml/device_description.xml"), "<root/>");
        try (SpeakerClient client = client(TestPatience.NETWORK, BIG)) {
            assertThat(client.get(speaker.address(), "/xml/device_description.xml", Step.DEVICE_DESCRIPTION, later()))
                .isEqualTo(new CallResult.Ok<>("<root/>"));
            assertThat(client.get(speaker.address(), "/missing", Step.DEVICE_DESCRIPTION, later()))
                .isEqualTo(new CallResult.BadAnswer<String>(Step.DEVICE_DESCRIPTION, BadReason.HTTP_STATUS));
        }
        assertThat(speaker.requests()).extracting(FakeSpeaker.Recorded::method).containsOnly("GET");
    }

    @Test
    void statusesMapToTheirResults() throws Exception {
        try (SpeakerClient client = client(TestPatience.NETWORK, BIG)) {
            speaker.fail("Play", 401, "");
            assertThat(soap(client, Action.PLAY, later())).isEqualTo(new CallResult.ApiDisabled<>(Step.PLAY));
            speaker.fail("Play", 403, "");
            assertThat(soap(client, Action.PLAY, later())).isEqualTo(new CallResult.ApiDisabled<>(Step.PLAY));
            speaker.fail("Play", 500, Fixtures.text("soap/fault-714.xml"));
            assertThat(soap(client, Action.PLAY, later()))
                .isEqualTo(new CallResult.Refused<Map<String, String>>(Refusal.UNPLAYABLE, 714, Step.PLAY));
            speaker.fail("Play", 500, Fixtures.text("soap/fault-no-code.xml"));
            assertThat(soap(client, Action.PLAY, later()))
                .isEqualTo(new CallResult.BadAnswer<Map<String, String>>(Step.PLAY, BadReason.HTTP_STATUS));
            speaker.fail("Play", 500, "not xml");
            assertThat(soap(client, Action.PLAY, later()))
                .isEqualTo(new CallResult.BadAnswer<Map<String, String>>(Step.PLAY, BadReason.UNPARSEABLE));
            speaker.fail("Play", 404, "");
            assertThat(soap(client, Action.PLAY, later()))
                .isEqualTo(new CallResult.BadAnswer<Map<String, String>>(Step.PLAY, BadReason.HTTP_STATUS));
            speaker.fail("Play", 200, "not xml");
            assertThat(soap(client, Action.PLAY, later()))
                .isEqualTo(new CallResult.BadAnswer<Map<String, String>>(Step.PLAY, BadReason.UNPARSEABLE));
            speaker.fail("Play", 200, Fixtures.text("soap/unrelated-response.xml"));
            assertThat(soap(client, Action.PLAY, later()))
                .isEqualTo(new CallResult.BadAnswer<Map<String, String>>(Step.PLAY, BadReason.UNPARSEABLE));
        }
    }

    @Test
    void aBodyOverTheCapIsTooLarge() throws Exception {
        speaker.answer("GetTransportInfo", Fixtures.text("soap/transport-info.xml"));
        try (SpeakerClient client = client(TestPatience.NETWORK, 100)) {
            assertThat(soap(client, Action.GET_TRANSPORT_INFO, later())).isEqualTo(
                new CallResult.BadAnswer<Map<String, String>>(Step.TRANSPORT_INFO, BadReason.TOO_LARGE));
        }
    }

    @Test
    void aStalledBodyTimesOutAtTheClientsOwnLimitWhenThatComesFirst() throws Exception {
        speaker.always("Play", new Stall());
        try (SpeakerClient client = client(SHORT, BIG)) {
            assertThat(soap(client, Action.PLAY, later())).isEqualTo(new CallResult.TimedOut<Map<String, String>>(
                Step.PLAY, true));
        }
    }

    @Test
    void theCallAfterAStalledBodyUsesANewConnection() throws Exception {
        speaker.once("Play", new Stall());
        speaker.answer("Play", Fixtures.text("soap/play-response.xml"));
        try (SpeakerClient client = client(SHORT, BIG)) {
            assertThat(soap(client, Action.PLAY, later())).isEqualTo(
                new CallResult.TimedOut<Map<String, String>>(Step.PLAY, true));
            assertThat(soap(client, Action.PLAY, later())).isEqualTo(new CallResult.Ok<>(Map.of()));
        }
        assertThat(speaker.requests()).extracting(FakeSpeaker.Recorded::remotePort).hasSize(2).doesNotHaveDuplicates();
    }

    @Test
    void aStalledBodyTimesOutAtTheCommandDeadlineWhenThatComesFirst() throws Exception {
        speaker.always("Play", new Stall());
        try (SpeakerClient client = client(TestPatience.NETWORK, BIG)) {
            assertThat(soap(client, Action.PLAY, Deadline.after(ticker, SHORT)))
                .isEqualTo(new CallResult.TimedOut<Map<String, String>>(Step.PLAY, false));
        }
    }

    @Test
    void aDeadlineThatHasPassedSendsNothing() throws Exception {
        try (SpeakerClient client = client(TestPatience.NETWORK, BIG)) {
            assertThat(soap(client, Action.PLAY, Deadline.after(ticker, Duration.ofSeconds(-1))))
                .isEqualTo(new CallResult.TimedOut<Map<String, String>>(Step.PLAY, false));
        }
        assertThat(speaker.requests()).isEmpty();
    }

    @Test
    void aStaleConnectionIsRetriedOnceForAnIdempotentAction() throws Exception {
        speaker.once("Pause", new Reset());
        speaker.answer("Pause", Fixtures.text("soap/pause-response.xml"));
        try (SpeakerClient client = client(TestPatience.NETWORK, BIG)) {
            assertThat(soap(client, Action.PAUSE, later())).isEqualTo(new CallResult.Ok<>(Map.of()));
        }
        assertThat(speaker.requests()).hasSize(2);
    }

    @Test
    void twoResetsInARowAreUnreachableForAnIdempotentAction() throws Exception {
        speaker.always("Pause", new Reset());
        try (SpeakerClient client = client(TestPatience.NETWORK, BIG)) {
            assertThat(soap(client, Action.PAUSE, later()))
                .isEqualTo(new CallResult.Unreachable<Map<String, String>>(Reason.RESET, Step.PAUSE));
        }
        assertThat(speaker.requests()).hasSize(2);
    }

    @Test
    void aResetIsNeverRetriedForNextOrPrevious() throws Exception {
        speaker.always("Next", new Reset());
        speaker.always("Previous", new Reset());
        try (SpeakerClient client = client(TestPatience.NETWORK, BIG)) {
            assertThat(soap(client, Action.NEXT, later()))
                .isEqualTo(new CallResult.BadAnswer<Map<String, String>>(Step.NEXT, BadReason.CONNECTION_RESET));
            assertThat(soap(client, Action.PREVIOUS, later())).isEqualTo(
                new CallResult.BadAnswer<Map<String, String>>(Step.PREVIOUS, BadReason.CONNECTION_RESET));
        }
        assertThat(speaker.requests()).hasSize(2);
    }

    @Test
    void aSpeakerThatIsNotListeningIsConnectRefused() throws Exception {
        InetSocketAddress closed = speaker.address();
        speaker.close();
        try (SpeakerClient client = client(TestPatience.NETWORK, BIG)) {
            assertThat(client.soap(closed, Action.PLAY, INSTANCE, later()))
                .isEqualTo(new CallResult.Unreachable<Map<String, String>>(Reason.CONNECT_REFUSED, Step.PLAY));
        }
    }

    @Test
    void anInterruptedCallStopsAndKeepsTheInterruptFlag() throws Exception {
        speaker.always("Play", new Stall());
        try (SpeakerClient client = client(TestPatience.NETWORK, BIG)) {
            Thread.currentThread().interrupt();
            CallResult<Map<String, String>> result = soap(client, Action.PLAY, later());

            assertThat(Thread.interrupted()).isTrue();
            assertThat(result).isEqualTo(new CallResult.TimedOut<Map<String, String>>(Step.PLAY, false));
        }
    }
}
