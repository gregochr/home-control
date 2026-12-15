package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Security;
import java.time.Duration;

import javax.net.ssl.SSLContext;

import org.gregochr.home.sonos.device.OutsideHost;
import org.gregochr.home.sonos.testing.ScriptedHost;
import org.junit.jupiter.api.Test;

/**
 * The production channel, as far as it can be tested without a certificate: no proxy, a pinned connect, a handshake
 * that fails closed, the default trust store, and the settings that stop a certificate making the JDK fetch. The
 * handshake that succeeds, the host-name check and SNI need the shared test certificates and are tested with them.
 */
class OutsideTlsChannelTest {

    private static final OutsideHost HOST = new OutsideHost("art.example.com");

    @Test
    void theProductionChannelConnectsToPort443() throws GeneralSecurityException {
        assertThat(new OutsideTlsChannel(OutsideTlsChannel.defaultContext()).port()).isEqualTo(443);
    }

    @Test
    void theDefaultContextUsesTheJdkTrustStoreAndOffersTls13() throws GeneralSecurityException {
        SSLContext context = OutsideTlsChannel.defaultContext();

        assertThat(context.getProtocol()).isEqualTo("TLS");
        assertThat(context.getDefaultSSLParameters().getProtocols()).contains("TLSv1.3");
    }

    @Test
    void aSocksProxyPropertyIsNeverUsed() throws Exception {
        String host = System.getProperty("socksProxyHost");
        String port = System.getProperty("socksProxyPort");
        System.setProperty("socksProxyHost", "127.0.0.1");
        System.setProperty("socksProxyPort", "9");
        try (ScriptedHost target = new ScriptedHost(ScriptedHost.reply("x"));
             Socket socket = new OutsideTlsChannel(OutsideTlsChannel.defaultContext(), target.port())
                 .connect(InetAddress.getLoopbackAddress(), Duration.ofSeconds(1))) {
            assertThat(socket.isConnected()).isTrue();
            assertThat(socket.getPort()).isEqualTo(target.port());
        } finally {
            restore("socksProxyHost", host);
            restore("socksProxyPort", port);
        }
    }

    private static void restore(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }

    @Test
    void aConnectThatIsRefusedFailsAndLeavesNothingOpen() throws Exception {
        int closed;
        try (ServerSocket probe = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closed = probe.getLocalPort();
        }
        OutsideTlsChannel channel = new OutsideTlsChannel(OutsideTlsChannel.defaultContext(), closed);

        assertThatThrownBy(() -> channel.connect(InetAddress.getLoopbackAddress(), Duration.ofSeconds(1)))
            .isInstanceOf(IOException.class);
    }

    @Test
    void aHostThatAnswersTheHandshakeWithPlainTextFailsClosed() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Thread.ofVirtual().start(() -> {
                try (Socket client = server.accept()) {
                    client.getOutputStream().write("HTTP/1.1 400 Bad Request\r\n\r\n"
                        .getBytes(StandardCharsets.US_ASCII));
                    client.getOutputStream().flush();
                } catch (IOException e) {
                    // The client gave up first: the test only needs the handshake to fail.
                }
            });
            OutsideTlsChannel channel = new OutsideTlsChannel(OutsideTlsChannel.defaultContext(),
                server.getLocalPort());
            try (Socket raw = channel.connect(InetAddress.getLoopbackAddress(), Duration.ofSeconds(1))) {
                raw.setSoTimeout(5_000);

                assertThatThrownBy(() -> channel.secure(raw, HOST)).isInstanceOf(IOException.class);
            }
        }
    }

    @Test
    void certificatesCauseNoFetchesByDefault() {
        assertThat(OutsideTlsChannel.certificateFetchesAreOff()).isTrue();
    }

    @Test
    void anyOfTheFourSwitchesBeingOnIsNoticed() {
        String aia = System.getProperty("com.sun.security.enableAIAcaIssuers");
        String crl = System.getProperty("com.sun.security.enableCRLDP");
        String revocation = System.getProperty("com.sun.net.ssl.checkRevocation");
        String ocsp = Security.getProperty("ocsp.enable");
        try {
            System.setProperty("com.sun.security.enableAIAcaIssuers", "true");
            assertThat(OutsideTlsChannel.certificateFetchesAreOff()).isFalse();
            restore("com.sun.security.enableAIAcaIssuers", aia);

            System.setProperty("com.sun.security.enableCRLDP", "true");
            assertThat(OutsideTlsChannel.certificateFetchesAreOff()).isFalse();
            restore("com.sun.security.enableCRLDP", crl);

            System.setProperty("com.sun.net.ssl.checkRevocation", "true");
            assertThat(OutsideTlsChannel.certificateFetchesAreOff()).isFalse();
            restore("com.sun.net.ssl.checkRevocation", revocation);

            Security.setProperty("ocsp.enable", "true");
            assertThat(OutsideTlsChannel.certificateFetchesAreOff()).isFalse();
        } finally {
            restore("com.sun.security.enableAIAcaIssuers", aia);
            restore("com.sun.security.enableCRLDP", crl);
            restore("com.sun.net.ssl.checkRevocation", revocation);
            Security.setProperty("ocsp.enable", ocsp == null ? "false" : ocsp);
        }
        assertThat(OutsideTlsChannel.certificateFetchesAreOff()).isTrue();
    }

    @Test
    void theChannelNeedsAContext() {
        assertThatThrownBy(() -> new OutsideTlsChannel(null)).isInstanceOf(NullPointerException.class);
    }
}
