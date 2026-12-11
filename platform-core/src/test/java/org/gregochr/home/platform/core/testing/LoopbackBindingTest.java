package org.gregochr.home.platform.core.testing;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;

import org.junit.jupiter.api.Test;

class LoopbackBindingTest {

    @Test
    void aServerOnLoopbackPasses() throws IOException {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.ofLiteral("127.0.0.1"))) {
            LoopbackBinding.assertServerIsBoundToLoopback(server.getLocalPort());
        }
    }

    @Test
    void aPortNothingListensOnLoopbackFailsNamingThePort() throws IOException {
        int free;
        try (ServerSocket probe = new ServerSocket(0, 1, InetAddress.ofLiteral("127.0.0.1"))) {
            free = probe.getLocalPort();
        }
        int port = free;

        assertThatThrownBy(() -> LoopbackBinding.assertServerIsBoundToLoopback(port))
            .isInstanceOf(AssertionError.class).hasMessageContaining("port " + port);
    }
}
