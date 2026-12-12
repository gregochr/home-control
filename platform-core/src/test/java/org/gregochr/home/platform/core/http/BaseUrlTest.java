package org.gregochr.home.platform.core.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class BaseUrlTest {

    private static final String SECRET = "secret-host.example.invalid";

    @Test
    void anAbsoluteHttpUrlWithAHostAndAPortIsKept() {
        assertThat(BaseUrl.parse("x.url", "http://127.0.0.1:8781")).isEqualTo(URI.create("http://127.0.0.1:8781"));
    }

    @Test
    void aTrailingSlashAndAMissingPathAreBothAcceptedAndNormalised() {
        assertThat(BaseUrl.parse("x.url", "http://127.0.0.1:8781/")).hasToString("http://127.0.0.1:8781");
        assertThat(BaseUrl.parse("x.url", "http://127.0.0.1")).hasToString("http://127.0.0.1");
        assertThat(BaseUrl.parse("x.url", "http://localhost:8781")).hasToString("http://localhost:8781");
    }

    @Test
    void anIpv6LiteralKeepsItsBrackets() {
        assertThat(BaseUrl.parse("x.url", "http://[::1]:8781")).hasToString("http://[::1]:8781");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "not a url", "https://" + SECRET + ":8781", "ftp://" + SECRET,
        "http://user@" + SECRET + ":8781", "http://" + SECRET + ":8781/path", "http://" + SECRET + ":8781?x=1",
        "http://" + SECRET + ":8781#frag", "/just/a/path", "http://:8781"})
    void everyBadUrlNamesItsPropertyAndNeverTheValue(String bad) {
        assertThatThrownBy(() -> BaseUrl.parse("x.url", bad)).isInstanceOf(IllegalArgumentException.class)
            .hasMessageStartingWith("x.url must be an absolute http URL")
            .message().doesNotContain(SECRET);
    }

    @Test
    void aSlashThenMoreIsAPathAndRefused() {
        assertThatThrownBy(() -> BaseUrl.parse("x.url", "http://127.0.0.1:8781//"))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
