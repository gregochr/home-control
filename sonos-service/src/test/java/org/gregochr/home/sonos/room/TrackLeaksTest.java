package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.sonos.device.Track;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** What of a speaker's track report may reach a room's state. */
class TrackLeaksTest {

    private static final String URI = "x-rincon-mp3radio://stream.example.com/live?token=abc123";
    private static final Played PLAYED = new Played(null, "Radio", URI);

    @Test
    void noTrackIsNoTrack() {
        assertThat(TrackLeaks.clean(null, PLAYED, null)).isNull();
    }

    @Test
    void anOrdinaryTrackIsKeptWhetherOrNotAnythingWasPlayed() {
        Track track = new Track("Title", "Artist", "Album");

        assertThat(TrackLeaks.clean(track, PLAYED, null)).isEqualTo(track);
        assertThat(TrackLeaks.clean(track, null, null)).isEqualTo(track);
    }

    @Test
    void aTitleThatIsThePlayedUriIsDroppedAndTheRestKept() {
        assertThat(TrackLeaks.clean(new Track(URI, "Artist", "Album"), PLAYED, null))
            .isEqualTo(new Track(null, "Artist", "Album"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"stream.example.com/live?token=abc123", "Now playing stream.example.com/live?token=abc123",
        "prefix " + URI + " suffix"})
    void aTextThatContainsThePlayedUriOrItsPathIsDropped(String text) {
        assertThat(TrackLeaks.clean(new Track(text, "Artist", null), PLAYED, null))
            .isEqualTo(new Track(null, "Artist", null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://other.example.com/a?x=1", "https://other.example.com/", "rtsp://h.example.com/x",
        "see x-sonosapi-stream://stream.example.com/s1"})
    void aTextThatLooksLikeAUrlWithASchemeIsDroppedWhateverWasPlayed(String text) {
        assertThat(TrackLeaks.clean(new Track(text, "Artist", "Album"), null, null))
            .isEqualTo(new Track(null, "Artist", "Album"));
    }

    @Test
    void everyTextFieldIsChecked() {
        assertThat(TrackLeaks.clean(new Track("T", URI, "http://h.example.com/x"), PLAYED, null))
            .isEqualTo(new Track("T", null, null));
    }

    @Test
    void aTrackWithNothingLeftIsNoTrack() {
        assertThat(TrackLeaks.clean(new Track(URI, null, "http://h.example.com/x"), PLAYED, null)).isNull();
    }

    @Test
    void aPlayedUriWithNoSchemeSeparatorOnlyDropsExactContainment() {
        Played plain = new Played("fav", null, "x-sonosapi-stream:s0001");

        assertThat(TrackLeaks.clean(new Track("Song: Part 1", "A", "B"), plain, null))
            .isEqualTo(new Track("Song: Part 1", "A", "B"));
        assertThat(TrackLeaks.clean(new Track("x-sonosapi-stream:s0001", "A", "B"), plain, null))
            .isEqualTo(new Track(null, "A", "B"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"stream.example.com/live?token=abc123", "STREAM.EXAMPLE.COM", "/live?token=abc123",
        "token=abc123", "Now on stream.example.com"})
    void aTextShowingAnyPartOfTheLoadedAddressIsDroppedWithNoPlayedMarker(String text) {
        assertThat(TrackLeaks.clean(new Track(text, "Artist", null), null, URI))
            .isEqualTo(new Track(null, "Artist", null));
    }

    @Test
    void theLoadedAddressIsCheckedAlongsideAStalePlayedMarker() {
        Played previous = new Played(null, "Previous", "x-rincon-mp3radio://old.example.com/a?token=old");

        assertThat(TrackLeaks.clean(new Track("stream.example.com/live?token=abc123", "old.example.com/a?token=old",
            "Album"), previous, URI)).isEqualTo(new Track(null, null, "Album"));
    }

    @Test
    void aBlankLoadedUriHidesNothing() {
        Track track = new Track("Title", "Artist", "Album");

        assertThat(TrackLeaks.clean(track, null, " ")).isEqualTo(track);
        assertThat(TrackLeaks.clean(track, new Played(null, null, ""), "")).isEqualTo(track);
    }
}
