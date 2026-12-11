package org.gregochr.home.admin.config;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.web.server.WebServer;

/**
 * A server whose bind address cannot be read is refused: the check fails closed. (A Tomcat on loopback passes, which
 * every test of the app that opens a port shows.)
 */
class BoundAddressListenerTest {

    /** A web server that is not Tomcat. */
    private static final class OtherServer implements WebServer {
        @Override
        public void start() {
            // Nothing to start.
        }

        @Override
        public void stop() {
            // Nothing to stop.
        }

        @Override
        public int getPort() {
            return 0;
        }
    }

    @Test
    void aServerWhoseAddressCannotBeReadIsRefused() {
        assertThatThrownBy(() -> BoundAddressListener.check(new OtherServer()))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("not loopback");
    }
}
