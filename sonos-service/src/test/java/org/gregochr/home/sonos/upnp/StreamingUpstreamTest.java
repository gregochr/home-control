package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import javax.net.ssl.SSLContext;

import org.gregochr.home.sonos.relay.Upstream;
import org.gregochr.home.sonos.testing.ScriptedHost;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The relay's client over loopback: the request, the address rules, the head bounds and secrecy. */
class StreamingUpstreamTest extends StationClientHarness {

    @Test
    void anHttpStationIsAskedForItsAudioAndTitlesAtThePinnedAddress() throws Exception {
        ScriptedHost server = host(ScriptedHost.reply("HTTP/1.0 200 OK\r\ncontent-type: audio/mpeg\r\n"
            + "icy-metaint: 8000\r\nServer: x\r\nServer: y\r\n\r\nAUDIO"));
        try (Upstream.Stream stream = open(client(server), "http://station.example.com:8000/live%20one?t=" + SECRET)) {
            assertThat(stream.status()).isEqualTo(200);
            assertThat(stream.contentType()).isEqualTo("audio/mpeg");
            assertThat(stream.hasLength()).isFalse();
            assertThat(stream.metadataInterval()).isEqualTo(8_000);
            assertThat(body(stream)).isEqualTo("AUDIO");
            assertThat(stream.toString()).isEqualTo("StationStream[redacted]");
        }
        assertThat(server.requests()).containsExactly("GET /live%20one?t=sEcReT HTTP/1.0\r\n"
            + "Host: station.example.com:8000\r\nUser-Agent: home-control\r\nAccept: */*\r\n"
            + "Accept-Encoding: identity\r\nIcy-MetaData: 1\r\nConnection: close\r\n\r\n");
        assertThat(looked).containsExactly("station.example.com.");
        assertThat(pinned).containsExactly(PUBLIC);
        assertThat(ports).containsExactly(8000);
    }

    @Test
    void anIcyStatusLineALengthAndNoPathAreRead() throws Exception {
        ScriptedHost server = host(ScriptedHost.reply("ICY 200 OK\r\nContent-Length: 5\r\n\r\nAUDIO"));
        try (Upstream.Stream stream = open(client(server), "HTTP://station.example.com")) {
            assertThat(stream.status()).isEqualTo(200);
            assertThat(stream.hasLength()).isTrue();
            assertThat(stream.contentType()).isNull();
            assertThat(stream.metadataInterval()).isZero();
        }
        assertThat(server.requests().getFirst()).startsWith("GET / HTTP/1.0\r\nHost: station.example.com\r\n");
        assertThat(ports).containsExactly(80);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ftp://station.example.com/", "station.example.com/x", "//station.example.com/x",
        "http://user@station.example.com/", "http://station.example.com/#part", "http://station.example.com:8/",
        "http://station.example.com:1023/", "http://station.example.com:65536/", "http://localhost/",
        "http://[::1]/", "http://2130706433/", "http://station.example.com/a b",
        "http:station.example.com", "http://printer.local/", ""})
    void anAddressOutsideTheRulesIsRefusedUnlooked(String url) throws Exception {
        assertUnsuitable(client(SSLContext.getDefault(), port -> port), url);
        assertThat(looked).isEmpty();
        assertThat(ports).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"inside.example.com", "unknown.example.com"})
    void aNameThatResolvesBadlyIsNeverConnectedTo(String name) throws Exception {
        assertRetryable(client(SSLContext.getDefault(), port -> port), "http://" + name + "/?t=" + SECRET);
        assertThat(ports).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"HTTP/2 200\r\n\r\n", "nonsense\r\n\r\n", "HTTP/1.1 200 OK\n\n",
        "HTTP/1.1 200 OK\r\nContent-Type: audio/aac\r\nContent-Type: text/html\r\n\r\n",
        "HTTP/1.1 200 OK\r\nno colon\r\n\r\n",
        "HTTP/1.1 200 OK\r\n: nameless\r\n\r\n", "HTTP/1.1 200 OK\r\nbare\rCR: x\r\n\r\n",
        "HTTP/1.1 200 OK\r\nContent-Type: audio/aac\r\n"})
    void aBadHeadIsRefusedAndMayBeTriedAgain(String answer) throws Exception {
        assertRetryable(client(host(ScriptedHost.reply(answer))), "http://station.example.com/a?t=" + SECRET);
    }

    @ParameterizedTest
    @ValueSource(strings = {"HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n",
        "HTTP/1.1 200 OK\r\nContent-Encoding: gzip\r\n\r\n", "HTTP/1.1 200 OK\r\nicy-metaint: many\r\n\r\n"})
    void aCodedBodyOrABadTitleIntervalIsUnsuitable(String answer) throws Exception {
        assertUnsuitable(client(host(ScriptedHost.reply(answer))), "http://station.example.com/a?t=" + SECRET);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Transfer-Encoding: chunked", "Content-Encoding: gzip", "icy-metaint: many"})
    void anErrorAnswerIsJustItsStatusWhateverItsBodyIs(String header) throws Exception {
        ScriptedHost server = host(ScriptedHost.reply("HTTP/1.1 503 Busy\r\n" + header + "\r\n\r\n"));
        try (Upstream.Stream stream = open(client(server), "http://station.example.com/a")) {
            assertThat(stream.status()).isEqualTo(503);
            assertThat(stream.metadataInterval()).isZero();
        }
    }

    @Test
    void theProductionClientIsRefusedWhileCertificatesMayCauseFetches() {
        String setting = "com.sun.net.ssl.checkRevocation";
        String before = System.getProperty(setting);
        System.setProperty(setting, "true");
        try {
            assertThatThrownBy(StreamingUpstream::production).isInstanceOf(IllegalStateException.class);
        } finally {
            if (before == null) {
                System.clearProperty(setting);
            } else {
                System.setProperty(setting, before);
            }
        }
    }

    @Test
    void theHeadIsBoundedInLinesBytesAndLineLength() throws Exception {
        String many = "a: b\r\n".repeat(OutsideResponses.HEADER_LINES_MAX + 1);
        String large = ("a: " + "b".repeat(5_000) + "\r\n").repeat(7);
        String line = "a: " + "b".repeat(OutsideResponses.HEADER_LINE_MAX) + "\r\n";
        String status = "HTTP/1.1 200 " + "o".repeat(OutsideResponses.STATUS_LINE_MAX) + "\r\n";
        for (String answer : List.of("HTTP/1.1 200 OK\r\n" + many, "HTTP/1.1 200 OK\r\n" + large,
                "HTTP/1.1 200 OK\r\n" + line, status)) {
            assertRefused(client(host(ScriptedHost.reply(answer + "\r\n"))), "http://station.example.com/a");
        }
    }

    @Test
    void theProductionClientRefusesTheSameAddressesAndShowsNone() throws Exception {
        StreamingUpstream production = closed(StreamingUpstream.production());
        assertRefused(production, "http://localhost/?t=" + SECRET);
        assertThat(StationUrl.parse("https://station.example.com/" + SECRET).toString())
            .isEqualTo("StationUrl[redacted]");
    }
}
