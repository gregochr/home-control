package org.gregochr.home.sonos.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Optional;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

/** The shape rules of an art reference: what can never be fetched, whatever the speaker says. */
class ArtShapeTest {

    private static final String H = "http:" + "//";

    @ParameterizedTest
    @ValueSource(strings = {
        "/getaa?s=1&u=x-sonos-" + "http:abc",
        "/getaa?s=1&u=x-sonos-http%3a%3aabc.mp3%3fsid%3d11",
        "/getaa?a",
        "/getaa?~-._!$&'()*+,=:@/?"})
    void aSpeakerRelativePathUnderGetaaIsFetchable(String path) {
        assertThat(ArtShape.parse(path)).hasValueSatisfying(target -> {
            assertThat(target).isInstanceOf(ArtShape.Relative.class);
            assertThat(((ArtShape.Relative) target).path().value()).isEqualTo(path);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "/other?x=1",
        "/getaa",
        "getaa?x=1",
        "//192.0.2.7/getaa?x",
        "/getaa?a b",
        "/getaa?a\\b",
        "/getaa?a#b",
        "/getaa?a;b",
        "/getaa?a\nb",
        "/getaa?aé",
        "/getaa?%",
        "/getaa?%4",
        "/getaa?%zz",
        "/getaa?x=%2e%2e",
        "/getaa?x=%2E",
        "/getaa?x=%2f",
        "/getaa?x=%2F",
        "/getaa?x=%5c",
        "/getaa?x=%5C",
        "/getaa?x/../y",
        "/getaa?x/./y",
        "/getaa?x/..",
        "/getaa?x/."})
    void aPathThatBreaksARuleIsNeverFetchable(String path) {
        assertThat(ArtShape.parse(path)).isEmpty();
    }

    @Test
    void aSlashAfterTheQueryStartedIsStillSplitIntoSegmentsAndDotSegmentsAreRefused() {
        assertThat(ArtShape.parse("/getaa?x/y/..")).isEmpty();
        assertThat(ArtShape.parse("/getaa?x/..y/z")).isPresent();
        assertThat(ArtShape.parse("/getaa?x/.y/z")).isPresent();
    }

    @Test
    void thePathLengthLimitIsExactlyTwoThousandAndFortyEightCharacters() {
        String limit = "/getaa?" + "a".repeat(ArtShape.MAX_LENGTH - ArtShape.PREFIX.length());
        assertThat(limit).hasSize(ArtShape.MAX_LENGTH);
        assertThat(ArtShape.parse(limit)).isPresent();
        assertThat(ArtShape.parse(limit + "a")).isEmpty();
    }

    @Test
    void nullIsNoArt() {
        assertThat(ArtShape.parse(null)).isEmpty();
        assertThat(ArtShape.path(null)).isEmpty();
    }

    @Test
    void anAbsoluteHttpUrlOnADottedQuadIsFetchableOnThatOneAddress() {
        Optional<ArtShape.Target> target = ArtShape.parse("http://192.0.2.7:1400/getaa?s=1");

        assertThat(target).hasValueSatisfying(found -> {
            assertThat(found).isInstanceOf(ArtShape.Absolute.class);
            assertThat(((ArtShape.Absolute) found).authority()).isEqualTo("192.0.2.7:1400");
            assertThat(((ArtShape.Absolute) found).path().value()).isEqualTo("/getaa?s=1");
        });
    }

    @Test
    void anAbsoluteUrlWithoutAPortKeepsTheAuthorityWithoutOne() {
        assertThat(ArtShape.parse("http://192.0.2.7/getaa?s=1")).hasValueSatisfying(found ->
            assertThat(((ArtShape.Absolute) found).authority()).isEqualTo("192.0.2.7"));
    }

    @Test
    void theSchemeIsCaseInsensitive() {
        assertThat(ArtShape.parse("HTTP://192.0.2.7:1400/getaa?s=1")).isPresent();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "https://192.0.2.7:1400/getaa?s=1",
        "file:///etc/passwd",
        "ftp://192.0.2.7/getaa?s=1",
        H + "lounge.example/getaa?s=1",
        H + "localhost:1400/getaa?s=1",
        H + "[:" + ":1]:1400/getaa?s=1",
        H + "192.0.2.7" + "@127." + "0.0.1:1400/getaa?s=1",
        H + "user:pw" + "@192.0.2.7:1400/getaa?s=1",
        "http://192.0.2.7:1400/getaa?s=1#frag",
        "http://192.0.2.7:1400/other?s=1",
        "http://192.0.2.7:1400",
        "http://192.0.2.7:1400/getaa",
        H + "2130706433/getaa?s=1",
        H + "0x7f." + "0.0.1/getaa?s=1",
        H + "0177." + "0.0.1/getaa?s=1",
        H + "127" + ".1/getaa?s=1",
        "http://192.0.2.256/getaa?s=1",
        "http://192.0.2.7:65536/getaa?s=1",
        "http://192.0.2.7:/getaa?s=1",
        "http://192.0.2.7:1400/getaa?x=%2e%2e%2f",
        "http://192.0.2.7:1400/getaa?x/../y",
        "http://192.0.2.7:1400/getaa?a b",
        "http:///getaa?s=1",
        "http://",
        "not a uri at all",
        ""})
    void anAbsoluteUrlThatBreaksARuleIsNeverFetchable(String url) {
        assertThat(ArtShape.parse(url)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {H + "0." + "0.0.0:65535/getaa?s=1", H + "255." + "255.255.255:1/getaa?s=1"})
    void theLimitsOfADottedQuadAndAPortAreAccepted(String url) {
        assertThat(ArtShape.parse(url)).isPresent();
    }

    @Test
    void anArtPathAndAnArtRefNeverShowTheirValueInAString() {
        ArtPath path = ArtShape.path("/getaa?s=secret").orElseThrow();

        assertThat(path.toString()).doesNotContain("secret");
        assertThat(new ArtRef("/getaa?s=secret").toString()).doesNotContain("secret");
        assertThat(ArtShape.parse("http://192.0.2.7:1400/getaa?s=secret").orElseThrow().toString())
            .doesNotContain("secret").doesNotContain("192.0.2.7");
    }

    @Test
    void constructingAnArtPathThatBreaksTheRulesFails() {
        assertThatThrownBy(() -> new ArtPath("/getaa?x/../y")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ArtPath("/elsewhere")).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @NullSource
    void aNullArtPathValueIsRefused(String value) {
        assertThatThrownBy(() -> new ArtPath(value)).isInstanceOf(RuntimeException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"a", "z", "A", "Z", "0", "9", "%00", "%09", "%0a", "%0f", "%0A", "%0F", "%a0", "%F0",
        "%41"})
    void theEdgesOfTheLettersDigitsAndHexDigitsAreAccepted(String text) {
        assertThat(ArtShape.parse("/getaa?" + text)).isPresent();
    }

    @ParameterizedTest
    @ValueSource(strings = {"`", "{", "[", "%0g", "%0G", "%0/", "%0:", "%0@", "%0`", "%g0", "%G0", "%/0", "%:0",
        "%@0", "%`0"})
    void justPastTheEdgesOfTheLettersDigitsAndHexDigitsIsRefused(String text) {
        assertThat(ArtShape.parse("/getaa?" + text)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"https:" + "//192.0.2.7:1400/getaa?x", "http:" + "//u" + "@192.0.2.7:1400/getaa?x",
        "http:" + "//192.0.2.7:1400/getaa?x#f", "http:/getaa?x", "http:getaa?x", "ftp:" + "//192.0.2.7:1400/getaa?x"})
    void anAbsoluteReferenceWithTheWrongSchemeUserInfoFragmentOrAuthorityIsRefused(String text) {
        assertThat(ArtShape.parse(text)).isEmpty();
    }

    @Test
    void theRedactedFormsOfTheShapeTypesNameThemButNothingElse() {
        assertThat(new ArtShape.Absolute("192.0.2.7:1400", ArtShape.path("/getaa?x").orElseThrow()))
            .hasToString("Absolute[redacted]");
        assertThat(new ArtRef("/getaa?x")).hasToString("ArtRef[redacted]");
        assertThat(ArtShape.path("/getaa?x").orElseThrow()).hasToString("ArtPath[redacted]");
    }
}
