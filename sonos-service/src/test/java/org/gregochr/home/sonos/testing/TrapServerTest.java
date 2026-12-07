package org.gregochr.home.sonos.testing;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.Socket;
import java.net.URI;

import org.junit.jupiter.api.Test;

/** The trap really does see a connection, so "it saw none" in the attack tests means something. */
class TrapServerTest {

    @Test
    void aFreshTrapSawNothingAndAConnectedOneDid() throws Exception {
        try (TrapServer trap = new TrapServer()) {
            assertThat(trap.sawConnection()).isFalse();

            URI uri = URI.create(trap.url());
            try (Socket client = new Socket(InetAddress.getLoopbackAddress(), uri.getPort())) {
                assertThat(client.isConnected()).isTrue();
                assertThat(trap.sawConnection()).isTrue();
            }
            assertThat(trap.sawConnection()).isFalse();
        }
    }
}
