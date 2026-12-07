package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Reason;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.gregochr.home.sonos.testing.FakeSpeaker.Held;
import org.gregochr.home.sonos.testing.FakeSpeaker.Reset;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What the GENA client does when the speaker does not simply answer. */
class GenaClientFailureTest {

    private static final String PATH = "/MediaRenderer/AVTransport/Event";
    private static final String CALLBACK = "http://192.0.2.1:3400/notify/abc";
    private static final String SID = "uuid:FAKE-SID-1";
    private static final Duration SHORT = Duration.ofMillis(400);
    private static final Duration LONG = TestPatience.NETWORK;

    private FakeSpeaker speaker;
    private GenaClient gena;

    @BeforeEach
    void start() {
        speaker = FakeSpeaker.start();
        gena = new GenaClient(Clock.systemUTC(), TestPatience.NETWORK, 1_000_000);
    }

    @AfterEach
    void stop() {
        gena.close();
        speaker.close();
    }

    private GenaResult subscribe() {
        return gena.subscribe(speaker.address(), EventService.AV_TRANSPORT, CALLBACK, LONG);
    }

    @Test
    void aSpeakerThatNeverAnswersTimesOutAtTheGivenLimit() {
        CountDownLatch gate = speaker.gate();
        speaker.always(FakeSpeaker.subscribe(PATH), new Held(gate, new Answer(200, "", Map.of())));
        speaker.always(FakeSpeaker.unsubscribe(PATH), new Held(gate, new Answer(200, "", Map.of())));
        assertThat(gena.subscribe(speaker.address(), EventService.AV_TRANSPORT, CALLBACK, SHORT))
            .isInstanceOf(GenaResult.TimedOut.class);
        assertThat(gena.renew(speaker.address(), EventService.AV_TRANSPORT, SID, SHORT))
            .isInstanceOf(GenaResult.TimedOut.class);
        assertThat(gena.unsubscribe(speaker.address(), EventService.AV_TRANSPORT, SID, SHORT))
            .isInstanceOf(GenaResult.TimedOut.class);
    }

    @Test
    void aLimitThatHasAlreadyPassedTimesOutWithoutCallingTheSpeaker() {
        assertThat(gena.subscribe(speaker.address(), EventService.AV_TRANSPORT, CALLBACK, Duration.ZERO))
            .isInstanceOf(GenaResult.TimedOut.class);
        assertThat(speaker.requests()).isEmpty();
    }

    @Test
    void aBodyThatNeverEndsTimesOutToo() {
        speaker.always(FakeSpeaker.subscribe(PATH), new FakeSpeaker.Stall());
        assertThat(gena.subscribe(speaker.address(), EventService.AV_TRANSPORT, CALLBACK, SHORT))
            .isInstanceOf(GenaResult.TimedOut.class);
    }

    @Test
    void anInterruptionIsATimeoutAndKeepsTheFlag() {
        Thread.currentThread().interrupt();
        try {
            assertThat(subscribe()).isInstanceOf(GenaResult.TimedOut.class);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void anAnswerBiggerThanTheCapFails() {
        try (GenaClient small = new GenaClient(Clock.systemUTC(), TestPatience.NETWORK, 4)) {
            speaker.always(FakeSpeaker.subscribe(PATH), new Answer(200, "much more than four bytes",
                Map.of("SID", SID)));
            assertThat(small.subscribe(speaker.address(), EventService.AV_TRANSPORT, CALLBACK, LONG))
                .isInstanceOf(GenaResult.Failed.class);
        }
    }

    @Test
    void aClosedPortIsUnreachableWithTheReasonRefused() throws IOException {
        InetSocketAddress closed;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closed = new InetSocketAddress(InetAddress.getLoopbackAddress(), socket.getLocalPort());
        }
        assertThat(gena.subscribe(closed, EventService.AV_TRANSPORT, CALLBACK, LONG))
            .isEqualTo(new GenaResult.Unreachable(Reason.CONNECT_REFUSED));
        assertThat(gena.unsubscribe(closed, EventService.AV_TRANSPORT, SID, LONG))
            .isEqualTo(new GenaResult.Unreachable(Reason.CONNECT_REFUSED));
    }

    @Test
    void aConnectionTheSpeakerClosesWithoutAnAnswerFails() {
        speaker.always(FakeSpeaker.subscribe(PATH), new Reset());
        assertThat(subscribe()).isInstanceOf(GenaResult.Failed.class);
    }
}
