package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketAddress;
import java.net.SocketException;
import java.util.Optional;

import org.junit.jupiter.api.Test;

class UdpRouteTest {

    /** A socket whose connect fails as it does with no route. */
    private static final class NoRoute extends DatagramSocket {

        NoRoute() throws SocketException {
            super();
        }

        @Override
        public void connect(SocketAddress address) throws SocketException {
            throw new SocketException("no route");
        }
    }

    @Test
    void theRouteToLoopbackIsLoopback() {
        Optional<InetAddress> source = new UdpRoute().sourceFor(InetAddress.getLoopbackAddress());
        assertThat(source).contains(InetAddress.getLoopbackAddress());
    }

    @Test
    void aSocketThatCannotBeOpenedMeansNoRoute() {
        UdpRoute route = new UdpRoute(() -> {
            throw new IOException("no socket");
        });
        assertThat(route.sourceFor(InetAddress.getLoopbackAddress())).isEmpty();
    }

    @Test
    void aSocketThatCannotConnectMeansNoRouteAndIsClosed() throws IOException {
        NoRoute socket = new NoRoute();
        UdpRoute route = new UdpRoute(() -> socket);
        assertThat(route.sourceFor(InetAddress.getLoopbackAddress())).isEmpty();
        assertThat(socket.isClosed()).isTrue();
    }
}
