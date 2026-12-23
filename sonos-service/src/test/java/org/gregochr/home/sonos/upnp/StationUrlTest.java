package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;

import org.gregochr.home.sonos.relay.UnsuitableException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The address rules, one bound at a time. */
class StationUrlTest {

    @ParameterizedTest
    @ValueSource(ints = {80, 443, 1024, 65_535})
    void theAllowedPortsAreKept(int port) throws IOException {
        assertThat(StationUrl.parse("http://station.example.com:" + port + "/").port()).isEqualTo(port);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 81, 1023, 65_536})
    void anyOtherPortIsRefused(int port) {
        assertThatThrownBy(() -> StationUrl.parse("http://station.example.com:" + port + "/"))
            .isInstanceOf(UnsuitableException.class);
    }

    @ParameterizedTest
    @CsvSource({
        "http://station.example.com , 80, station.example.com, /",
        "https://station.example.com , 443, station.example.com, /",
        "http://station.example.com:80/a, 80, station.example.com, /a",
        "https://station.example.com:443/a, 443, station.example.com, /a",
        "http://station.example.com:443/a, 443, station.example.com:443, /a",
        "https://station.example.com:80/a, 80, station.example.com:80, /a",
        "http://station.example.com:8000?q=1, 8000, station.example.com:8000, /?q=1"})
    void thePortHostHeaderAndTargetAreMadeFromTheAddress(String address, int port, String authority, String target)
            throws IOException {
        StationUrl url = StationUrl.parse(address);
        assertThat(url.port()).isEqualTo(port);
        assertThat(url.authority()).isEqualTo(authority);
        assertThat(url.target()).isEqualTo(target);
    }

    @ParameterizedTest
    @CsvSource({
        "http://station.example.com/l/a, http://other.example.com/b, false, other.example.com, /b",
        "http://station.example.com/l/a, https://other.example.com/b, true, other.example.com, /b",
        "https://station.example.com/l/a, https://other.example.com/b, true, other.example.com, /b",
        "http://station.example.com:8000/l/a?x=1, b, false, station.example.com:8000, /l/b",
        "https://station.example.com:8443/l/a, /b, true, station.example.com:8443, /b"})
    void aRedirectLeadsWhereItSays(String from, String location, boolean tls, String authority, String target)
            throws IOException {
        StationUrl next = StationUrl.parse(from).redirected(location);
        assertThat(next.tls()).isEqualTo(tls);
        assertThat(next.authority()).isEqualTo(authority);
        assertThat(next.target()).isEqualTo(target);
    }

    @Test
    void aRedirectNeverLeadsFromHttpsToHttp() throws IOException {
        StationUrl secure = StationUrl.parse("https://station.example.com/a");
        assertThatThrownBy(() -> secure.redirected("http://station.example.com/a"))
            .isInstanceOf(UnsuitableException.class);
    }
}
