package org.gregochr.home.sonos.upnp;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Optional;

import org.gregochr.home.sonos.device.OutsideHost;

/**
 * A station address that has passed the rules (docs/STEP-11.md section 4): {@code http} or {@code https}, an outside
 * host name (never an IP literal), no user-info or fragment, and port 80, 443 or 1024 to 65535.
 *
 * @param tls whether it is {@code https}
 * @param host the host
 * @param port the port
 * @param target the path and query, as sent
 */
record StationUrl(boolean tls, OutsideHost host, int port, String target) {

    private static final int HTTP = 80;
    private static final int HTTPS = 443;
    private static final int UNPRIVILEGED = 1_024;
    private static final int HIGHEST = 65_535;

    static StationUrl parse(String text) throws IOException {
        try {
            return of(new URI(new URI(text).toASCIIString()));
        } catch (URISyntaxException e) {
            // Its message holds the address, so only its type is kept.
            throw refused(e.getClass().getSimpleName());
        }
    }

    /** The address a redirect leads to, judged from scratch; never from {@code https} to {@code http}. */
    StationUrl redirected(String location) throws IOException {
        URI next;
        try {
            URI base = new URI((tls ? "https://" : "http://") + authority() + target);
            next = base.resolve(new URI(location));
        } catch (URISyntaxException | IllegalArgumentException e) {
            throw refused(e.getClass().getSimpleName());
        }
        StationUrl judged = parse(next.toString());
        if (tls && !judged.tls()) {
            throw refused("downgrade");
        }
        return judged;
    }

    /** The value of the {@code Host} header. */
    String authority() {
        return port == (tls ? HTTPS : HTTP) ? host.name() : host.name() + ":" + port;
    }

    private static StationUrl of(URI uri) throws IOException {
        boolean tls = tls(uri.getScheme());
        Optional<OutsideHost> host = OutsideHost.parse(uri.getHost());
        if (host.isEmpty() || uri.getRawUserInfo() != null || uri.getRawFragment() != null) {
            throw refused("rules");
        }
        String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        String query = uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery();
        return new StationUrl(tls, host.get(), port(uri.getPort(), tls), path + query);
    }

    private static boolean tls(String scheme) throws IOException {
        String lowered = scheme == null ? "" : scheme.toLowerCase(Locale.ROOT);
        if (!"https".equals(lowered) && !"http".equals(lowered)) {
            throw refused("scheme");
        }
        return "https".equals(lowered);
    }

    private static int port(int given, boolean tls) throws IOException {
        if (given < 0) {
            return tls ? HTTPS : HTTP;
        }
        if (given != HTTP && given != HTTPS && (given < UNPRIVILEGED || given > HIGHEST)) {
            throw refused("port");
        }
        return given;
    }

    private static IOException refused(String why) {
        return new IOException("Station address refused: " + why);
    }

    @Override
    public String toString() {
        return "StationUrl[redacted]";
    }
}
