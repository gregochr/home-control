package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.SSLContext;

import org.gregochr.home.platform.core.media.ImageType;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.FakeTls;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.testing.TestPki;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.device.OutsideHost;
import org.gregochr.home.sonos.device.OutsidePath;
import org.gregochr.home.sonos.device.OutsideTarget;
import org.gregochr.home.sonos.testing.ExpiringFetch;
import org.gregochr.home.sonos.testing.Fetches;
import org.gregochr.home.sonos.testing.Images;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.ScriptedHost;
import org.gregochr.home.sonos.testing.StderrCapture;
import org.gregochr.home.sonos.testing.TlsHost;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The production channel and the fetcher over real TLS, against a server with certificates from the shared test PKI:
 * the handshake, the host-name check (the test that catches a forgotten {@code endpointIdentificationAlgorithm}),
 * trust, SNI, the protocol, and a handshake that is never answered.
 */
class OutsideTlsFetchTest {

    private static final long CAP = 1_024;
    private static final String NAME = "art.example.com";
    private static final OutsideTarget TARGET = new OutsideTarget(OutsideHost.parse(NAME).orElseThrow(),
        OutsidePath.parse("/cover.png?w=300").orElseThrow());
    private static final byte[] PNG = Images.png(300, 300);
    private static final InetAddress LOOPBACK = InetAddress.getLoopbackAddress();

    private TestPki.Issued root;
    private TlsHost host;
    private ScriptedHost silent;
    private OutsideArtFetcher fetcher;

    @BeforeEach
    void makeRoot() throws Exception {
        root = TestPki.root("Test Root");
    }

    @AfterEach
    void stop() throws IOException {
        if (fetcher != null) {
            fetcher.close();
        }
        if (host != null) {
            host.close();
        }
        if (silent != null) {
            silent.close();
        }
    }

    private static ScriptedHost.Script image() {
        return out -> {
            out.write(("HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: " + PNG.length + "\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII));
            out.write(PNG);
        };
    }

    private void serveWith(TestPki.Issued leaf, SSLContext client) throws Exception {
        host = new TlsHost(FakeTls.serverContext(leaf), image());
        fetcher = new OutsideArtFetcher(new OutsideTlsChannel(client, host.port()), Duration.ofSeconds(1), CAP);
    }

    private ArtResult fetch(Duration within) {
        return Fetches.result(fetcher.fetch(TARGET, LOOPBACK, Deadline.after(Ticker.system(), within)));
    }

    private void assertRefusedBeforeAnyRequest() {
        assertThat(fetch(TestPatience.NETWORK)).isEqualTo(new ArtResult.SpeakerError());
        Eventually.await("the server saw the handshake fail", () -> host.handshakeFailures() == 1);
        assertThat(host.requests()).isEmpty();
    }

    @Test
    void aCertificateForTheHostFromATrustedRootIsFetchedOverTls13WithSni() throws Exception {
        serveWith(TestPki.leafForName(root, NAME), TlsHost.clientTrusting(root));

        assertThat(fetch(TestPatience.NETWORK)).isEqualTo(new ArtResult.Image(ImageType.PNG, PNG));
        assertThat(host.serverNames()).containsExactly(NAME);
        assertThat(host.protocols()).containsExactly("TLSv1.3");
        assertThat(host.requests().get(0)).startsWith("GET /cover.png?w=300 HTTP/1.1\r\nHost: art.example.com\r\n");
    }

    @Test
    void aTrustedCertificateIssuedForAnotherNameIsRefusedAndNothingIsSent() throws Exception {
        serveWith(TestPki.leafForName(root, "other.example.com"), TlsHost.clientTrusting(root));

        assertRefusedBeforeAnyRequest();
    }

    @Test
    void aCertificateWithNoNameAtAllIsRefused() throws Exception {
        serveWith(TestPki.leaf(root, "unrelated", TestPki.LEAF_FROM, TestPki.LEAF_TO), TlsHost.clientTrusting(root));

        assertRefusedBeforeAnyRequest();
    }

    @Test
    void aCertificateFromAnUntrustedRootIsRefused() throws Exception {
        TestPki.Issued stranger = TestPki.root("Stranger");
        serveWith(TestPki.leafForName(stranger, NAME), TlsHost.clientTrusting(root));

        assertRefusedBeforeAnyRequest();
    }

    @Test
    void aSelfSignedCertificateIsRefused() throws Exception {
        serveWith(TestPki.selfSignedLeaf(NAME), TlsHost.clientTrusting(root));

        assertRefusedBeforeAnyRequest();
    }

    @Test
    void aHandshakeThatIsNeverAnsweredIsCutAtTheDeadlineAndTheHostSeesTheConnectionEnd() throws Exception {
        silent = new ScriptedHost(out -> {
        });
        OutsideTlsChannel real = new OutsideTlsChannel(TlsHost.clientTrusting(root), silent.port());
        AtomicBoolean entered = new AtomicBoolean();
        fetcher = new OutsideArtFetcher(new OutsideChannel() {
            @Override
            public Socket connect(InetAddress address, Duration timeout) throws IOException {
                return real.connect(address, timeout);
            }

            @Override
            public Socket secure(Socket connected, OutsideHost wanted) throws IOException {
                entered.set(true);
                return real.secure(connected, wanted);
            }
        }, Duration.ofSeconds(1), CAP);
        ExpiringFetch running = new ExpiringFetch(fetcher, TARGET, LOOPBACK);
        Eventually.await("the exchange reached the handshake", entered::get);

        running.expire();

        assertThat(running.result()).isEqualTo(new ArtResult.TimedOut());
        // The host reads a request head until a blank line or the end of the connection, which a TLS client hello
        // never has, so a head is recorded only when the client closes.
        Eventually.await("the host saw the client close", () -> !silent.requests().isEmpty());
    }

    @Test
    void aFailedHandshakeClosesTheSocketItWasGiven() throws Exception {
        serveWith(TestPki.leafForName(root, "other.example.com"), TlsHost.clientTrusting(root));
        OutsideTlsChannel channel = new OutsideTlsChannel(TlsHost.clientTrusting(root), host.port());
        try (Socket connected = channel.connect(LOOPBACK, Duration.ofSeconds(1))) {
            assertThatThrownBy(() -> channel.secure(connected, TARGET.host())).isInstanceOf(IOException.class);

            assertThat(connected.isClosed()).isTrue();
        }
    }

    @Test
    void aCertificateForAnotherNameLeavesNoNameOrPathInTheLogOrOnStderr() throws Exception {
        serveWith(TestPki.leafForName(root, "other-secret.example.com"), TlsHost.clientTrusting(root));
        try (LogCapture logs = new LogCapture(); StderrCapture stderr = new StderrCapture()) {
            assertThat(fetch(TestPatience.NETWORK)).isEqualTo(new ArtResult.SpeakerError());
            fetcher.close();

            assertThat(String.join(" ", logs.everything())).doesNotContain("other-secret", "art.example.com",
                "cover.png", "127.0.0.1");
            assertThat(stderr.text()).doesNotContain("other-secret", "art.example.com", "cover.png", "127.0.0.1");
        }
    }
}
