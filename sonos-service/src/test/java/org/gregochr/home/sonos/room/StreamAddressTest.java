package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Which texts show a stream's address, or enough of it to matter. */
class StreamAddressTest {

    private static final StreamAddress ADDRESS =
        StreamAddress.of("x-rincon-mp3radio://User:Pw@Stream.example.com:8000/Live/a?token=abc123#frag");

    @Test
    void theUriIsSplitIntoHostTailAndQuery() {
        assertThat(ADDRESS.rest()).isEqualTo("user:pw@stream.example.com:8000/live/a?token=abc123#frag");
        assertThat(ADDRESS.host()).isEqualTo("stream.example.com:8000");
        assertThat(ADDRESS.tail()).isEqualTo("/live/a?token=abc123#frag");
        assertThat(ADDRESS.query()).isEqualTo("token=abc123#frag");
    }

    @Test
    void aUriWithNoSchemeSeparatorHasNoRestHostTailOrQuery() {
        StreamAddress plain = StreamAddress.of("x-sonosapi-stream:s0001");

        assertThat(plain.rest()).isEmpty();
        assertThat(plain.host()).isEmpty();
        assertThat(plain.tail()).isEmpty();
        assertThat(plain.query()).isEmpty();
        assertThat(plain.shownBy("Song: Part 1")).isFalse();
        assertThat(plain.shownBy("X-Sonosapi-Stream:S0001")).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"x-rincon-mp3radio://user:pw@stream.example.com:8000/live/a?token=abc123#frag",
        "user:pw@stream.example.com:8000/live/a?token=abc123#frag", "At STREAM.example.com:8000 now",
        "/live/a?token=abc123", "live/a?tok", "token=abc123#frag", "stream.example.com:8000/live/a"})
    void aTextShowingTheAddressOrAPartOfItIsShown(String text) {
        assertThat(ADDRESS.shownBy(text)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Live", "A", "token", "Radio 4", "frag", "8000", "com", ".com", "Song: Part 1"})
    void anOrdinaryTextIsNotShown(String text) {
        assertThat(ADDRESS.shownBy(text)).isFalse();
    }

    @Test
    void aTrailingPartOfTheHostWithADotIsShown() {
        StreamAddress plain = StreamAddress.of("http://stream.example.com/live");

        assertThat(plain.shownBy("example.com")).isTrue();
        assertThat(plain.shownBy("stream.example.com")).isTrue();
    }

    @Test
    void aHostWithNoDotIsNotHiddenAsAWord() {
        StreamAddress local = StreamAddress.of("x-rincon-mp3radio:" + "//localhost/live");

        assertThat(local.shownBy("Localhost")).isFalse();
        assertThat(local.shownBy("localhost/live")).isTrue();
        assertThat(local.shownBy("x-rincon-mp3radio:" + "//localhost/live")).isTrue();
    }

    @Test
    void aUriWithNoPathHasNoTailToShow() {
        StreamAddress bare = StreamAddress.of("http://stream.example.com");

        assertThat(bare.tail()).isEmpty();
        assertThat(bare.query()).isEmpty();
        assertThat(bare.shownBy("stream.example.com")).isTrue();
        assertThat(bare.shownBy("Radio")).isFalse();
    }
}
