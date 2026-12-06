package org.gregochr.home.hue.bridge;

import java.net.http.HttpClient;
import java.security.GeneralSecurityException;
import java.time.Duration;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;

/**
 * The bridge's two HTTP clients, both HTTP/1.1 and both trusting only {@link BridgeTrust}: one for every command
 * call, and one for the event stream. Neither sets a request timeout, because on Java 25 that timeout covers only
 * the response headers; {@link BridgeTransport} bounds each call with an overall deadline instead.
 *
 * @param command the client for every PUT and GET
 * @param stream the client for the event stream only
 */
public record BridgeHttpClients(HttpClient command, HttpClient stream) implements AutoCloseable {

    /**
     * Builds both clients.
     *
     * @param trust the trust manager
     * @param connectTimeout how long a connect may take
     * @return the clients
     */
    public static BridgeHttpClients create(BridgeTrust trust, Duration connectTimeout) {
        SSLContext context = sslContext(trust, "TLS");
        return new BridgeHttpClients(client(context, connectTimeout), client(context, connectTimeout));
    }

    private static HttpClient client(SSLContext context, Duration connectTimeout) {
        return HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .sslContext(context)
            .connectTimeout(connectTimeout)
            .build();
    }

    // The protocol is a parameter only so a test can reach the catch below, which the "TLS" protocol never takes.
    static SSLContext sslContext(BridgeTrust trust, String protocol) {
        try {
            SSLContext context = SSLContext.getInstance(protocol);
            context.init(null, new TrustManager[] {trust}, null);
            return context;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("The TLS context for the bridge cannot be built", e);
        }
    }

    /** Stops both clients and cancels what they are doing. */
    @Override
    public void close() {
        command.shutdownNow();
        stream.shutdownNow();
    }
}
