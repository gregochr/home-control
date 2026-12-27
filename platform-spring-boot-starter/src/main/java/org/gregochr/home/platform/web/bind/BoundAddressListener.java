package org.gregochr.home.platform.web.bind;

import java.net.InetAddress;

import org.apache.coyote.AbstractProtocol;
import org.gregochr.home.platform.core.bind.BindCheck;
import org.springframework.boot.tomcat.TomcatWebServer;
import org.springframework.boot.web.server.WebServer;
import org.springframework.boot.web.server.context.WebServerInitializedEvent;
import org.springframework.context.ApplicationListener;

/**
 * Fails startup if a web server of the app (the main one, or a separate management one) listens anywhere but on
 * loopback. {@link BindCheckListener} checks what is configured; this checks what the container actually bound, so an
 * override that slipped past it cannot put the app on the LAN. A server that is not Tomcat is refused, since its
 * address cannot be read.
 *
 * <p>The starter does not register it: an app that must stay on this machine declares it as a bean, beside asking for
 * {@link BindCheckListener}.
 */
public final class BoundAddressListener implements ApplicationListener<WebServerInitializedEvent> {

    @Override
    public void onApplicationEvent(WebServerInitializedEvent event) {
        check(event.getWebServer());
    }

    /** Checks one server's bound address. */
    static void check(WebServer server) {
        BindCheck.checkBound(addressOf(server));
    }

    /** The address Tomcat's connector listens on, null for every interface; any other server is refused. */
    private static InetAddress addressOf(WebServer server) {
        if (server instanceof TomcatWebServer tomcat) {
            return ((AbstractProtocol<?>) tomcat.getTomcat().getConnector().getProtocolHandler()).getAddress();
        }
        throw new IllegalStateException("The web server is not Tomcat, so its bound address cannot be read and the "
            + "app refuses to start");
    }
}
