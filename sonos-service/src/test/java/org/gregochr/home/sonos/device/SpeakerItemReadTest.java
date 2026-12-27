package org.gregochr.home.sonos.device;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;

import org.gregochr.home.platform.core.media.MusicItem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** The addresses a speaker may report for an item, read back (docs/STEP-12.md section 4). */
class SpeakerItemReadTest {

    private static final String PLAYLIST = "pl.00000000000000000000000000000000";
    private static final String CONTAINER = "x-rincon-cpcontainer:";
    private static final String HTTP = "x-sonos-" + "http:";

    private static MusicItem music(MusicItem.Type type, String id) {
        return new MusicItem(MusicItem.Provider.APPLE_MUSIC, type, id);
    }

    static Stream<Arguments> built() {
        return Stream.of(
            Arguments.of(music(MusicItem.Type.ALBUM, "1234567890")),
            Arguments.of(music(MusicItem.Type.PLAYLIST, PLAYLIST)),
            Arguments.of(music(MusicItem.Type.TRACK, "1".repeat(20))));
    }

    @ParameterizedTest
    @MethodSource("built")
    void whatIsBuiltReadsBackWithOrWithoutTheSpeakersQuery(MusicItem item) {
        String uri = SpeakerItem.of(item).uri();

        assertThat(SpeakerItem.read(uri)).contains(item);
        assertThat(SpeakerItem.read(uri + "?sid=204&flags=8300&sn=1")).contains(item);
        assertThat(SpeakerItem.read(uri.replace("%3a", "%3A"))).contains(item);
        assertThat(SpeakerItem.read(uri + "?flags=1")).contains(item);
    }

    @Test
    void aTrackMayBeReportedUnderTheHttpSchemeAndAContainerUnderAnyKey() {
        assertThat(SpeakerItem.read(HTTP + "song%3a123?sid=204&flags=1&sn=1"))
            .contains(music(MusicItem.Type.TRACK, "123"));
        assertThat(SpeakerItem.read(HTTP + "10032020song%3a123")).contains(music(MusicItem.Type.TRACK, "123"));
        assertThat(SpeakerItem.read(CONTAINER + "0004206Calbum%3a123")).contains(music(MusicItem.Type.ALBUM, "123"));
        assertThat(SpeakerItem.read(CONTAINER + "album%3a123")).contains(music(MusicItem.Type.ALBUM, "123"));
    }

    static Stream<Arguments> enqueued() {
        return Stream.of(
            Arguments.of(CONTAINER + "1006206cplaylist%3a" + PLAYLIST, music(MusicItem.Type.PLAYLIST, PLAYLIST)),
            Arguments.of(CONTAINER + "1004206calbum%3a1234567890", music(MusicItem.Type.ALBUM, "1234567890")),
            Arguments.of("song%3a1234567890", music(MusicItem.Type.TRACK, "1234567890")));
    }

    /** The forms a speaker reported as what its queue was filled from (probe 12.0), with made-up ids. */
    @ParameterizedTest
    @MethodSource("enqueued")
    void whatASpeakerReportsItsQueueWasFilledFromIsItsItem(String uri, MusicItem item) {
        assertThat(SpeakerItem.read(uri)).contains(item);
    }

    /**
     * Also seen in probe 12.0, with made-up ids: the current track's own addresses, a playlist started in the Sonos
     * app from the person's own library (a private id, unrelated to the share link's) and that playlist's tracks. The
     * last has a share link's form of id, so that nothing but the leading word keeps it from being read as one.
     */
    @ParameterizedTest
    @ValueSource(strings = {
        "x-sonos-" + "http:song%3a1234567890.mp4?sid=204&flags=8232&sn=1",
        "x-sonosapi-hls-static:song%3a1234567890?sid=204&flags=8232&sn=1",
        "x-rincon-cpcontainer:00060000libraryplaylist%3ap.0000000000?sid=204&flags=0&sn=1",
        "x-sonos-" + "http:librarytrack%3ai.0000000000.mp4?sid=204&flags=8232&sn=1",
        "x-rincon-cpcontainer:00060000libraryplaylist%3a" + PLAYLIST + "?sid=204&flags=0&sn=1"})
    void aTracksOwnAddressAndALibraryPlaylistAreNoItem(String uri) {
        assertThat(SpeakerItem.read(uri)).isEmpty();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
        "song%3a123?sid=12", "song%3a123?sid=204&sid=12", "song%3a123?sid=", "song%3a123?sid=2040",
        "artist%3a123", "x-rincon-cpcontainer:1004206cartist%3a123", "x-rincon-mp3radio:song%3a123",
        "x-rincon-queue:RINCON_00000000000101400#0", "song:123", "song%3a", "song%3a12a", "song%3a1%3a2",
        "song%3a12\"", "song%3a12<", "song%3a12\n", "song%3a111111111111111111111", "song%3a123.mp4",
        "album%3apl.0", "playlist%3a123", "100420calbum%3a123", "x-rincon-cpcontainer:1004206calbum%3a123#0"})
    void anythingElseIsNoItem(String uri) {
        assertThat(SpeakerItem.read(uri)).isEmpty();
    }
}
