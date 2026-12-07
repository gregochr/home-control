package org.gregochr.home.sonos.upnp.link;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Properties;

/**
 * Creates the NOTIFY listener's {@link HttpServer}. On JDK 25 the request and response time limits and the
 * connection cap are {@code static final} in the server implementation, read once by the first server the JVM
 * creates, and {@code maxReqTime} covers the header phase too (a client that trickles its headers is closed, which
 * no handler-level timer could do). So the factory sets them before it creates the server, each only if not already
 * set: 5 s, 5 s and 64 connections. The surefire {@code argLine} sets the same values for tests, whose fakes may
 * create a server first.
 */
final class NotifyServerFactory {

    private static final String[][] DEFAULTS = {
        {"sun.net.httpserver.maxReqTime", "5"},
        {"sun.net.httpserver.maxRspTime", "5"},
        {"jdk.httpserver.maxConnections", "64"},
    };

    private NotifyServerFactory() {
    }

    /**
     * Sets each limit that is not set yet.
     *
     * @param properties the properties to complete
     */
    static void applyDefaults(Properties properties) {
        for (String[] entry : DEFAULTS) {
            properties.putIfAbsent(entry[0], entry[1]);
        }
    }

    /**
     * Creates a server bound to an address.
     *
     * @param bind the address and port
     * @return the server, not yet started
     * @throws IOException if it cannot bind
     */
    static HttpServer create(InetSocketAddress bind) throws IOException {
        applyDefaults(System.getProperties());
        return HttpServer.create(bind, 0);
    }
}
