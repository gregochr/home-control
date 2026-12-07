package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Clock;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.EventService;
import org.junit.jupiter.api.Test;

class GenaTcpResetTest {

    /**
     * The 4a-deferred case: a TCP reset (a raw socket closed with a zero linger time sends RST, not FIN). It is not
     * an answer, so it is a failure, which {@code DeadlineExchange} reports as a reset or as another failure.
     */
    @Test
    void aTcpResetIsAFailureNotAnAnswer() throws Exception {
        try (GenaClient gena = new GenaClient(Clock.systemUTC(), TestPatience.NETWORK, 1_000_000);
             ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Thread resetter = Thread.ofVirtual().start(() -> {
                try (Socket accepted = server.accept()) {
                    accepted.getInputStream().read();
                    accepted.setSoLinger(true, 0);
                } catch (IOException e) {
                    // The test ends the server; nothing to do.
                }
            });
            InetSocketAddress target = new InetSocketAddress(InetAddress.getLoopbackAddress(),
                server.getLocalPort());
            assertThat(gena.subscribe(target, EventService.AV_TRANSPORT, "http://192.0.2.1:3400/notify/abc", TestPatience.NETWORK))
                .isInstanceOf(GenaResult.Failed.class);
            resetter.join(TestPatience.NETWORK);
        }
    }
}
