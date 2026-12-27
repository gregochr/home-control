package org.gregochr.home.platform.core.media;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The share links that are read, and those that are not (docs/STEP-12.md sections 1 and 3). */
class ShareLinkTest {

    private static final String PLAYLIST = "pl.00000000000000000000000000000000";

    private static ShareLink apple(MusicItem.Type type, String id) {
        return new ShareLink(MusicItem.Provider.APPLE_MUSIC, type, id);
    }

    static Stream<Arguments> links() {
        return Stream.of(
            Arguments.of("https://music.apple.com/gb/playlist/dinner/" + PLAYLIST, MusicItem.Type.PLAYLIST,
                PLAYLIST),
            Arguments.of("https://music.apple.com/us/album/a-name/111", MusicItem.Type.ALBUM, "111"),
            Arguments.of("https://music.apple.com/gb/album/a-name/111?i=222", MusicItem.Type.TRACK, "222"),
            Arguments.of("https://music.apple.com/gb/album/a-name/111?l=en&i=222&x", MusicItem.Type.TRACK, "222"),
            Arguments.of("https://music.apple.com/gb/album/a-name/111?l=en", MusicItem.Type.ALBUM, "111"),
            Arguments.of("https://music.apple.com/gb/song/a-name/333", MusicItem.Type.TRACK, "333"),
            Arguments.of("HTTPS://Music.Apple.COM/de/album/%C3%A9/111", MusicItem.Type.ALBUM, "111"),
            Arguments.of("https://music.apple.com/gb/playlist/a/" + PLAYLIST + "?i=5", MusicItem.Type.PLAYLIST,
                PLAYLIST));
    }

    @ParameterizedTest
    @MethodSource("links")
    void aShareLinkIsReadForItsTypeAndId(String link, MusicItem.Type type, String id) {
        assertThat(ShareLink.parse(link)).contains(apple(type, id));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "http://music.apple.com/gb/album/a/1",
        "music.apple.com/gb/album/a/1",
        "https://itunes.apple.com/gb/album/a/1",
        "https://music.apple.com.example.com/gb/album/a/1",
        "https://musıc.apple.com/gb/album/a/1",
        "https://muſic.apple.com/gb/album/a/1",
        "https://music.apple.com./gb/album/a/1",
        "https://user@music.apple.com/gb/album/a/1",
        "https://music.apple.com:443/gb/album/a/1",
        "https://music.apple.com:/gb/album/a/1",
        "https:///gb/album/a/1",
        "https:music.apple.com",
        "https://music.apple.com/gb/album/1",
        "https://music.apple.com/gb/album/a/1/",
        "https://music.apple.com/gb/album/a/1/more",
        "https://music.apple.com//album/a/1",
        "https://music.apple.com/gb/album//1",
        "https://music.apple.com/gb/artist/a/1",
        "https://music.apple.com/gb/station/a/ra.0",
        "https://music.apple.com/gb/album/a/1?i=2&i=3",
        "https://music.apple.com/gb/album/a/1?i=2&%69=3",
        "https://music.apple.com/gb/album/a/1?%69=3",
        "https://music.apple.com/gb/song/a/1?i=2&i=2",
        "https://music.apple.com/gb/album/a b/1",
        "https://music.apple.com/gb/album/a/<1>",
        "not a link"})
    void anythingElseIsNotRead(String link) {
        assertThat(ShareLink.parse(link)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"album/a/abc|ALBUM|abc", "album/a/111?i=|TRACK|", "album/a/111?i|TRACK|",
        "playlist/a/111|PLAYLIST|111"})
    void theIdIsGivenAsTheLinkHasItForTheCallerToCheck(String example) {
        String[] parts = example.split("\\|", -1);

        assertThat(ShareLink.parse("https://music.apple.com/gb/" + parts[0]))
            .contains(apple(MusicItem.Type.valueOf(parts[1]), parts[2]));
    }

    @Test
    void aLinkOfTheLongestLengthIsReadAndOneLongerIsNot() {
        String longest = "https://music.apple.com/gb/album/" + "a".repeat(2_048 - 35) + "/1";

        assertThat(longest).hasSize(ShareLink.MAX_LENGTH);
        assertThat(ShareLink.parse(longest)).contains(apple(MusicItem.Type.ALBUM, "1"));
        assertThat(ShareLink.parse(longest + "1")).isEmpty();
    }

    @Test
    void aLinkGivesItsItemOnlyIfItsIdIsOneOfItsType() {
        assertThat(apple(MusicItem.Type.TRACK, "4321").item())
            .contains(new MusicItem(MusicItem.Provider.APPLE_MUSIC, MusicItem.Type.TRACK, "4321"));
        assertThat(apple(MusicItem.Type.PLAYLIST, "4321").item()).isEmpty();
    }

    @Test
    void theIdIsNotShownByToString() {
        assertThat(apple(MusicItem.Type.TRACK, "4321")).hasToString("ShareLink[apple-music:track]");
    }
}
