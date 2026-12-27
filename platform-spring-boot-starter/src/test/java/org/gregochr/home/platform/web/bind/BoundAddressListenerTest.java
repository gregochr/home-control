package org.gregochr.home.platform.web.bind;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;

import org.apache.catalina.connector.Connector;
import org.apache.catalina.startup.Tomcat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.tomcat.TomcatWebServer;
import org.springframework.boot.web.server.Shutdown;
import org.springframework.boot.web.server.WebServer;
import org.springframework.boot.web.server.servlet.context.AnnotationConfigServletWebServerApplicationContext;
import org.springframework.boot.web.server.servlet.context.ServletWebServerInitializedEvent;

/**
 * A server whose bind address cannot be read is refused: the check fails closed. (That the listener stops no app that
 * listens on loopback is shown by every test of admin-app that opens a port.)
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

    /**
     * A Tomcat web server that never listens on a port: its connector, told to listen on this address, is never
     * added to the service, so nothing binds. The server is built the way the app's own is, without being started.
     */
    private static TomcatWebServer tomcatOn(String address, Path base) {
        Connector connector = new Connector();
        connector.setPort(0);
        connector.setProperty("address", address);
        Tomcat tomcat = new Tomcat() {
            @Override
            public Connector getConnector() {
                return connector;
            }
        };
        tomcat.setBaseDir(base.toString());
        tomcat.addContext("", base.toString());
        return new TomcatWebServer(tomcat, false, Shutdown.IMMEDIATE);
    }

    @Test
    void aTomcatThatIsToListenOnEveryInterfaceIsRefused(@TempDir Path base) throws Exception {
        TomcatWebServer server = tomcatOn("0.0.0.0", base);
        try {
            assertThatThrownBy(() -> BoundAddressListener.check(server)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not loopback");
        } finally {
            server.stop();
        }
    }

    @Test
    void aTomcatThatIsToListenOnLoopbackPasses(@TempDir Path base) throws Exception {
        TomcatWebServer server = tomcatOn("127.0.0.1", base);
        try {
            assertThatCode(() -> BoundAddressListener.check(server)).doesNotThrowAnyException();
        } finally {
            server.stop();
        }
    }

    @Test
    void theEventOfALoopbackServerStartingIsAccepted(@TempDir Path base) throws Exception {
        TomcatWebServer server = tomcatOn("127.0.0.1", base);
        try {
            ServletWebServerInitializedEvent event = new ServletWebServerInitializedEvent(server,
                new AnnotationConfigServletWebServerApplicationContext());

            assertThatCode(() -> new BoundAddressListener().onApplicationEvent(event)).doesNotThrowAnyException();
        } finally {
            server.stop();
        }
    }

    @Test
    void theEventOfAServerStartingChecksThatServer() {
        ServletWebServerInitializedEvent event = new ServletWebServerInitializedEvent(new OtherServer(),
            new AnnotationConfigServletWebServerApplicationContext());

        assertThatThrownBy(() -> new BoundAddressListener().onApplicationEvent(event))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("cannot be read");
    }

    @Test
    void aServerWhoseAddressCannotBeReadIsRefused() {
        assertThatThrownBy(() -> BoundAddressListener.check(new OtherServer()))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("not Tomcat")
            .hasMessageContaining("cannot be read").hasMessageContaining("refuses to start");
    }
}
