package org.gregochr.home.platform.web.endpoint;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;

import org.gregochr.home.platform.web.fixture.LampTestApplication;
import org.gregochr.home.platform.web.fixture.ManualTime;
import org.gregochr.home.platform.web.fixture.RawHttp;
import org.gregochr.home.platform.web.fixture.SseClient;
import org.gregochr.home.platform.web.sse.SseSessions;
import org.gregochr.home.platform.web.sse.SubscriberSlots;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

/**
 * {@code HEAD /v1/events} answers at once and never opens a stream: the container discards a HEAD body, so a stream
 * opened for it would never notice its client leave and would hold its slot for good.
 */
@Tag("spring")
@SpringBootTest(classes = LampTestApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ManualTime.class)
class EventsHeadTest {

    private static final String LOOPBACK = InetAddress.getLoopbackAddress().getHostAddress();

    @LocalServerPort
    private int port;

    @Autowired
    private SubscriberSlots slots;

    @Autowired
    private SseSessions sessions;

    private RawHttp.Response head() throws Exception {
        return RawHttp.send(port, "HEAD /v1/events HTTP/1.1\r\nHost: 127.0.0.1:" + port
            + "\r\nAccept: text/event-stream\r\nX-Client-Id: test_client\r\nConnection: close\r\n", new byte[0]);
    }

    @Test
    void aHeadEndsAtOnceWithTheStreamHeadersAndNoBodyAndHoldsNothing() throws Exception {
        RawHttp.Response response = head();
        assertThat(response.status()).isEqualTo(200);
        assertThat(response.text()).containsIgnoringCase("Content-Type: text/event-stream").endsWith("\r\n\r\n");
        assertThat(slots.held(LOOPBACK)).isZero();
        assertThat(sessions.count()).isZero();
    }

    @Test
    void moreHeadsThanTheAddressLimitStillLeaveRoomForAStream() throws Exception {
        for (int i = 0; i <= SubscriberSlots.PER_ADDRESS; i++) {
            assertThat(head().status()).isEqualTo(200);
        }
        assertThat(slots.held(LOOPBACK)).isZero();
        try (SseClient client = SseClient.open(port, null)) {
            assertThat(client.status()).isEqualTo(200);
            assertThat(client.nextEvent().data()).contains("\"type\":\"snapshot\"");
        }
    }
}
