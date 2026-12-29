package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.sonos.device.StreamTarget;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The rules for a stream URL and its title. */
class StreamUrlsTest {

    private static void rejects(String url, String title) {
        assertThatThrownBy(() -> StreamUrls.target(url, title)).isInstanceOfSatisfying(CommandRejectedException.class,
            e -> assertThat(e.problem().type()).isEqualTo(ProblemType.INVALID_REQUEST));
    }

    @Test
    void aPlainHttpUrlBecomesTheSchemeTheSpeakersPlay() {
        StreamTarget target = StreamUrls.target("http://stream.example.com:8000/live?x=1", "Radio");

        assertThat(target.uri()).isEqualTo("x-rincon-mp3radio://stream.example.com:8000/live?x=1");
        assertThat(target.title()).isEqualTo("Radio");
    }

    @Test
    void aSecureUrlKeepsItsSchemeAndIsNeverDowngraded() {
        assertThat(StreamUrls.target("https://stream.example.com/live", "Radio").uri())
            .isEqualTo("https://stream.example.com/live");
    }

    @Test
    void theSchemeMatchesInAnyCase() {
        assertThat(StreamUrls.target("HTTP://stream.example.com/a", "t").uri())
            .isEqualTo("x-rincon-mp3radio://stream.example.com/a");
        assertThat(StreamUrls.target("HtTpS://stream.example.com/a", "t").uri())
            .isEqualTo("https://stream.example.com/a");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "ftp://stream.example.com/a", "file:///etc/passwd",
        "x-rincon-mp3radio://stream.example.com/a", "stream.example.com/a", "http:///a", "http:opaque", "http://user@stream.example.com/a",
        "http://user:pw@stream.example.com/a", "http://stream.example.com/a b", "http://stream.example.com/a\tb",
        "http://stream.example.com/\u0000", "http://stream.example.com/\n", "javascript:alert(1)",
        "http://stream.example.com/%zz", "http://stream.example.com/\u0085",
        "http://stream.example.com/\ufffe", "http://stream.example.com/\uffff",
        "http://stream.example.com/\ud800", "http://stream.example.com/\u200b",
        "http://stream.example.com/\u202e", "http://stream.example.com/\u00e9",
        "http://stream.example.com/\u3000", "http://stream.example.com/\ud83c\udfb5",
        "http://stream.example.com:99999/a", "http://stream.example.com:65536/a",
        "http://stream.example.com:0/a", "http://stream.example.com:-1/a"})
    void aUrlThatBreaksARuleIsRefused(String url) {
        rejects(url, "Radio");
    }

    @Test
    void thePortLimitsAreAccepted() {
        assertThat(StreamUrls.target("http://stream.example.com:1/a", "t").uri()).contains(":1/a");
        assertThat(StreamUrls.target("http://stream.example.com:65535/a", "t").uri()).contains(":65535/a");
        assertThat(StreamUrls.target("http://stream.example.com/a", "t").uri())
            .isEqualTo("x-rincon-mp3radio://stream.example.com/a");
    }

    @Test
    void aMissingUrlIsRefused() {
        rejects(null, "Radio");
    }

    @Test
    void aUrlOfExactlyTheLimitIsAcceptedAndOneOverIsRefused() {
        String prefix = "http://h.example.com/";
        String atLimit = prefix + "a".repeat(StreamUrls.MAX_URL - prefix.length());

        assertThat(StreamUrls.target(atLimit, "t").uri()).hasSize(atLimit.length() - "http".length()
            + "x-rincon-mp3radio".length());
        rejects(atLimit + "a", "t");
    }

    @Test
    void aBlankOrMissingTitleIsRefused() {
        rejects("http://h.example.com/a", " ");
        rejects("http://h.example.com/a", "");
        rejects("http://h.example.com/a", null);
        rejects("http://h.example.com/a", "\u0007\u202e");
    }

    @Test
    void aTitleIsCleanedAndCutAndKeepsOnlyCharactersXmlAllows() {
        String title = "  A\u0007B\u202eC $( D\ufffe\uffff\ud800 E ".concat("x".repeat(StreamUrls.MAX_TITLE));

        String cleaned = StreamUrls.target("http://h.example.com/a", title).title();

        assertThat(cleaned).startsWith("ABC  D E").hasSizeLessThanOrEqualTo(StreamUrls.MAX_TITLE).doesNotContain("$(");
    }

    @Test
    void aCharacterRemovedForXmlCannotJoinACommandSubstitution() {
        String joined = "$" + '\ufffe' + "(";

        rejects("http://h.example.com/a", joined);
        assertThat(StreamUrls.clean("a" + joined + "b")).isEqualTo("ab");
    }

    @Test
    void aTitleKeepsAstralCharactersWhole() {
        assertThat(StreamUrls.target("http://h.example.com/a", "\ud83c\udfb5 Tune").title())
            .isEqualTo("\ud83c\udfb5 Tune");
    }

    @Test
    void aTitleKeepsPrivateUseCharactersAndDropsTheNonCharactersAroundThem() {
        assertThat(StreamUrls.target("http://h.example.com/a", "a\ue000b\ufffec\ud7ffd").title())
            .isEqualTo("a\ue000bc\ud7ffd");
    }

    @Test
    void theTargetNeverPrintsTheUri() {
        StreamTarget target = StreamUrls.target("http://h.example.com/secret-token", "Radio");

        assertThat(target.toString()).doesNotContain("secret-token").doesNotContain("h.example.com");
    }
}
