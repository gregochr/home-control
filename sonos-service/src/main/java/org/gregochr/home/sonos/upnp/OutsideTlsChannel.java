package org.gregochr.home.sonos.upnp;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.Objects;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;

import org.gregochr.home.sonos.device.OutsideHost;

/**
 * The production way to reach an outside host (ADR-0032): a plain socket with no proxy, connected to the pinned
 * address, with TLS layered on it for the host name.
 *
 * <ul>
 *   <li>{@code new Socket(Proxy.NO_PROXY)}, so no SOCKS or proxy system property is ever consulted;
 *   <li>the {@link SSLContext} is a constructor argument. {@link #defaultContext()} builds it from the JDK's
 *       default trust store, with no custom trust manager and no custom hostname verifier;
 *   <li>on the layered socket {@code endpointIdentificationAlgorithm} is set to {@code HTTPS} (it is off by default
 *       there), the protocols to TLS 1.3 and 1.2, and the handshake is run before anything is written.
 * </ul>
 *
 * <p>Revocation is not checked, and certificates cause no fetches: {@code com.sun.security.enableAIAcaIssuers},
 * {@code ocsp.enable}, {@code com.sun.security.enableCRLDP} and {@code com.sun.net.ssl.checkRevocation} stay off
 * (see {@link #certificateFetchesAreOff()}).
 */
public final class OutsideTlsChannel implements OutsideChannel {

    private static final String[] PROTOCOLS = {"TLSv1.3", "TLSv1.2"};
    private static final int HTTPS_PORT = 443;

    private final SSLContext context;
    private final int port;

    /**
     * Creates the channel.
     *
     * @param context the TLS context; production uses {@link #defaultContext()}
     */
    public OutsideTlsChannel(SSLContext context) {
        this(context, HTTPS_PORT);
    }

    /**
     * Creates a channel for another port. Only tests use it, to reach a server on loopback; the public constructor
     * always means 443.
     *
     * @param context the TLS context
     * @param port the port to connect to
     */
    OutsideTlsChannel(SSLContext context, int port) {
        this.context = Objects.requireNonNull(context, "context");
        this.port = port;
    }

    /**
     * The port this channel connects to.
     *
     * @return 443 in production
     */
    int port() {
        return port;
    }

    /**
     * Builds the production context from the JDK's default trust store.
     *
     * @return the context
     * @throws GeneralSecurityException if the default trust store cannot be loaded
     */
    public static SSLContext defaultContext() throws GeneralSecurityException {
        TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init((java.security.KeyStore) null);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, trust.getTrustManagers(), null);
        return context;
    }

    /**
     * Tells whether every setting that lets a certificate make the JDK fetch something is off.
     *
     * @return true if AIA chasing, OCSP, CRL distribution points and the revocation check are all off
     */
    public static boolean certificateFetchesAreOff() {
        return !Boolean.getBoolean("com.sun.security.enableAIAcaIssuers")
            && !Boolean.parseBoolean(java.security.Security.getProperty("ocsp.enable"))
            && !Boolean.getBoolean("com.sun.security.enableCRLDP")
            && !Boolean.getBoolean("com.sun.net.ssl.checkRevocation");
    }

    @Override
    public Socket connect(InetAddress address, Duration timeout) throws IOException {
        Socket socket = new Socket(Proxy.NO_PROXY);
        boolean connected = false;
        try {
            socket.connect(new InetSocketAddress(address, port), (int) Math.max(1, timeout.toMillis()));
            connected = true;
            return socket;
        } finally {
            if (!connected) {
                socket.close();
            }
        }
    }

    @Override
    public Socket secure(Socket connected, OutsideHost host) throws IOException {
        SSLSocket tls = (SSLSocket) context.getSocketFactory().createSocket(connected, host.name(), port, true);
        boolean secured = false;
        try {
            SSLParameters parameters = tls.getSSLParameters();
            parameters.setEndpointIdentificationAlgorithm("HTTPS");
            parameters.setProtocols(PROTOCOLS);
            tls.setSSLParameters(parameters);
            tls.startHandshake();
            secured = true;
            return tls;
        } finally {
            if (!secured) {
                tls.close();
            }
        }
    }
}
