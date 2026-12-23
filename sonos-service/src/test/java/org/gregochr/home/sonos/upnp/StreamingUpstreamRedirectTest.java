package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLContext;

import org.gregochr.home.platform.core.testing.FakeTls;
import org.gregochr.home.platform.core.testing.TestPki;
import org.gregochr.home.sonos.relay.Upstream;
import org.gregochr.home.sonos.testing.ScriptedHost;
import org.gregochr.home.sonos.testing.TlsHost;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The relay's client over TLS, and its one redirect. */
class StreamingUpstreamRedirectTest extends StationClientHarness {

    @Test
    void anHttpsStationIsReachedOverTlsForItsName() throws Exception {
        TestPki.Issued root = TestPki.root("Root");
        TlsHost server = closed(new TlsHost(FakeTls.serverContext(TestPki.leafForName(root, "station.example.com")),
            out -> out.write((HEAD + "AUDIO").getBytes(StandardCharsets.US_ASCII))));
        StreamingUpstream client = client(TlsHost.clientTrusting(root), port -> server.port());
        try (Upstream.Stream stream = open(client, "https://station.example.com/x")) {
            assertThat(body(stream)).isEqualTo("AUDIO");
        }
        assertThat(server.serverNames()).containsExactly("station.example.com");
        assertThat(ports).containsExactly(443);
        assertRefused(client, "https://other.example.com/x?t=" + SECRET);
    }

    @Test
    void oneRedirectIsFollowedAndTheTargetIsLookedUpAgain() throws Exception {
        ScriptedHost target = host(ScriptedHost.reply(HEAD + "THERE"));
        ScriptedHost first = host(ScriptedHost.reply(
            "HTTP/1.1 302 Found\r\nLocation: http://other.example.com:9000/b?" + SECRET + "\r\n\r\n"));
        StreamingUpstream client = client(SSLContext.getDefault(),
            port -> port == 9000 ? target.port() : first.port());
        try (Upstream.Stream stream = open(client, "http://station.example.com/a")) {
            assertThat(body(stream)).isEqualTo("THERE");
        }
        assertThat(looked).containsExactly("station.example.com.", "other.example.com.");
        assertThat(target.requests().getFirst()).startsWith("GET /b?sEcReT HTTP/1.0\r\n");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Transfer-Encoding: chunked", "Content-Encoding: gzip", "icy-metaint: many"})
    void aRedirectIsFollowedWhateverItsOwnBodyIs(String header) throws Exception {
        AtomicReference<String> answer = new AtomicReference<>(
            "HTTP/1.1 302 Found\r\nLocation: /b\r\n" + header + "\r\n\r\n");
        ScriptedHost server = host(out -> out.write(answer.getAndSet(HEAD + "THERE")
            .getBytes(StandardCharsets.US_ASCII)));
        try (Upstream.Stream stream = open(client(server), "http://station.example.com/a")) {
            assertThat(body(stream)).isEqualTo("THERE");
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {301, 303, 307, 308})
    void aRelativeRedirectIsResolvedAgainstTheAddress(int status) throws Exception {
        AtomicReference<String> answer = new AtomicReference<>(
            "HTTP/1.1 " + status + " Moved\r\nLocation: next?q=1\r\n\r\n");
        ScriptedHost server = host(out -> out.write(answer.getAndSet(HEAD).getBytes(StandardCharsets.US_ASCII)));
        try (Upstream.Stream stream = open(client(server), "http://station.example.com/live/a")) {
            assertThat(stream.status()).isEqualTo(200);
        }
        assertThat(server.requests().get(1)).startsWith("GET /live/next?q=1 HTTP/1.0\r\n");
    }

    @Test
    void anHttpStationMayRedirectToHttps() throws Exception {
        TestPki.Issued root = TestPki.root("Root");
        TlsHost secure = closed(new TlsHost(FakeTls.serverContext(TestPki.leafForName(root, "other.example.com")),
            out -> out.write((HEAD + "SAFE").getBytes(StandardCharsets.US_ASCII))));
        ScriptedHost plain = host(ScriptedHost.reply(
            "HTTP/1.1 302 Found\r\nLocation: https://other.example.com/b\r\n\r\n"));
        StreamingUpstream client = client(TlsHost.clientTrusting(root),
            port -> port == 443 ? secure.port() : plain.port());
        try (Upstream.Stream stream = open(client, "http://station.example.com/a")) {
            assertThat(body(stream)).isEqualTo("SAFE");
        }
    }

    @Test
    void anHttpsStationNeverRedirectsToHttp() throws Exception {
        TestPki.Issued root = TestPki.root("Root");
        TlsHost secure = closed(new TlsHost(FakeTls.serverContext(TestPki.leafForName(root, "station.example.com")),
            out -> out.write(("HTTP/1.1 302 Found\r\nLocation: http://station.example.com/" + SECRET
                + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII))));
        assertUnsuitable(client(TlsHost.clientTrusting(root), port -> secure.port()),
            "https://station.example.com/a");
        assertThat(ports).containsExactly(443);
    }

    @ParameterizedTest
    @ValueSource(strings = {"HTTP/1.1 302 Found\r\nLocation: http://station.example.com/again\r\n\r\n",
        "HTTP/1.1 302 Found\r\n\r\n",
        "HTTP/1.1 302 Found\r\nLocation: /a\r\nLocation: /b\r\n\r\n",
        "HTTP/1.1 302 Found\r\nLocation: http://inside.example.com/\r\n\r\n"})
    void aSecondOrFailingRedirectMayBeTriedAgain(String answer) throws Exception {
        assertRetryable(client(host(ScriptedHost.reply(answer))), "http://station.example.com/a?t=" + SECRET);
    }

    @ParameterizedTest
    @ValueSource(strings = {"HTTP/1.1 302 Found\r\nLocation: http://station.example.com:22/\r\n\r\n",
        "HTTP/1.1 302 Found\r\nLocation: http://192.0.2.7/\r\n\r\n",
        "HTTP/1.1 302 Found\r\nLocation: http://station.example.com/bad path/sEcReT\r\n\r\n"})
    void aRedirectToARefusedAddressIsUnsuitable(String answer) throws Exception {
        assertUnsuitable(client(host(ScriptedHost.reply(answer))), "http://station.example.com/a?t=" + SECRET);
    }

    @Test
    void anErrorStatusIsHandedBackWithoutFollowingItsLocation() throws Exception {
        ScriptedHost server = host(ScriptedHost.reply("HTTP/1.1 404 No\r\nLocation: /x\r\n\r\n"));
        try (Upstream.Stream stream = open(client(server), "http://station.example.com/a")) {
            assertThat(stream.status()).isEqualTo(404);
        }
        assertThat(server.connections()).isEqualTo(1);
    }
}
