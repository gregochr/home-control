package org.gregochr.home.sonos.testing;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.ExtendedSSLSession;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SNIServerName;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;

import org.gregochr.home.platform.core.testing.TestPki;

/**
 * A TLS server on loopback with a certificate from the shared test PKI. It records what a client did: the request
 * heads it read, the server names the client sent (SNI), the protocol negotiated, and how many handshakes failed,
 * so a test can prove a client never wrote a request into a connection whose certificate it refused.
 */
public final class TlsHost implements AutoCloseable {

    private final SSLServerSocket server;
    private final ScriptedHost.Script script;
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final List<String> serverNames = new CopyOnWriteArrayList<>();
    private final List<String> protocols = new CopyOnWriteArrayList<>();
    private final List<Socket> open = new CopyOnWriteArrayList<>();
    private final AtomicInteger handshakeFailures = new AtomicInteger();

    /**
     * Starts the server.
     *
     * @param context the server context ({@code FakeTls.serverContext(leaf)})
     * @param script what to play after the request head was read
     * @throws IOException if loopback cannot be bound
     */
    public TlsHost(SSLContext context, ScriptedHost.Script script) throws IOException {
        this.server = (SSLServerSocket) context.getServerSocketFactory().createServerSocket(0, 50,
            InetAddress.getLoopbackAddress());
        this.script = script;
        Thread.ofVirtual().name("tls-host").start(this::acceptLoop);
    }

    /**
     * A client context that trusts exactly the given roots.
     *
     * @param roots the trusted roots
     * @return the context
     * @throws Exception if the key store cannot be built
     */
    public static SSLContext clientTrusting(TestPki.Issued... roots) throws Exception {
        KeyStore store = KeyStore.getInstance("PKCS12");
        store.load(null, null);
        int at = 0;
        for (TestPki.Issued root : roots) {
            store.setCertificateEntry("root" + at++, root.certificate());
        }
        TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(store);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, trust.getTrustManagers(), null);
        return context;
    }

    /**
     * The port.
     *
     * @return the port
     */
    public int port() {
        return server.getLocalPort();
    }

    /**
     * The request heads read over completed handshakes.
     *
     * @return the heads
     */
    public List<String> requests() {
        return List.copyOf(requests);
    }

    /**
     * The host names clients sent in the handshake.
     *
     * @return the names
     */
    public List<String> serverNames() {
        return List.copyOf(serverNames);
    }

    /**
     * The protocols negotiated.
     *
     * @return the names, such as TLSv1.3
     */
    public List<String> protocols() {
        return List.copyOf(protocols);
    }

    /**
     * How many handshakes failed on the server side.
     *
     * @return the count
     */
    public int handshakeFailures() {
        return handshakeFailures.get();
    }

    private void acceptLoop() {
        while (!server.isClosed()) {
            try {
                Socket client = server.accept();
                open.add(client);
                Thread.ofVirtual().name("tls-connection").start(() -> serve((SSLSocket) client));
            } catch (IOException e) {
                return;
            }
        }
    }

    private void serve(SSLSocket client) {
        try (client) {
            client.startHandshake();
            record(client);
            requests.add(head(client.getInputStream()));
            script.play(client.getOutputStream());
            client.getOutputStream().flush();
        } catch (IOException e) {
            handshakeFailures.incrementAndGet();
        } catch (Exception e) {
            // A script that fails ends the connection.
        }
    }

    private void record(SSLSocket client) {
        protocols.add(client.getSession().getProtocol());
        if (client.getSession() instanceof ExtendedSSLSession session) {
            for (SNIServerName name : session.getRequestedServerNames()) {
                if (name instanceof SNIHostName host) {
                    serverNames.add(host.getAsciiName());
                }
            }
        }
    }

    private static String head(InputStream in) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        String end = "\r\n\r\n";
        int matched = 0;
        while (matched < end.length()) {
            int next = in.read();
            if (next < 0) {
                break;
            }
            bytes.write(next);
            matched = next == end.charAt(matched) ? matched + 1 : next == '\r' ? 1 : 0;
        }
        return bytes.toString(StandardCharsets.ISO_8859_1);
    }

    @Override
    public void close() throws IOException {
        server.close();
        for (Socket socket : open) {
            socket.close();
        }
    }
}
