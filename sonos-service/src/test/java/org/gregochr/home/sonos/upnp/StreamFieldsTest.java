package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.gregochr.home.sonos.device.Track;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** A station's now-playing text that is a list of fields instead of a line (some of the BBC's). */
class StreamFieldsTest {

    private static final String DIDL_START = "<DIDL-Lite xmlns:dc=\"http://purl.org/dc/elements/1.1/\" "
        + "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\" "
        + "xmlns:r=\"urn:schemas-rinconnetworks-com:metadata-1-0/\" "
        + "xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\"><item id=\"1\" parentID=\"0\">";

    private static String titled(String tag, String text) {
        return "<" + tag + ">" + text + "</" + tag + ">";
    }

    private static Track track(String streamContent) throws XmlRejectedException {
        String escaped = streamContent.replace("&", "&amp;").replace("<", "&lt;");
        return DidlParser.track(DIDL_START + titled("dc:title", "Track 9") + titled("dc:creator", "Artist 9")
            + titled("upnp:album", "Album 9") + titled("r:streamContent", escaped) + "</item></DIDL-Lite>")
            .orElse(null);
    }

    static Stream<Arguments> fields() {
        return Stream.of(
            // The shape seen live: an empty last field.
            Arguments.of("XX X|TYPE=SNG|TITLE 2026-27|ARTIST Artist 1 16:25 – 19:00|ALBUM",
                new Track("2026-27", "Artist 1 16:25 – 19:00", null)),
            Arguments.of("XX|TYPE=SNG|TITLE Track 1|ARTIST Artist 1|ALBUM Album 1",
                new Track("Track 1", "Artist 1", "Album 1")),
            Arguments.of("ALBUM Album 1|ARTIST Artist 1|TITLE Track 1|TYPE=SNG",
                new Track("Track 1", "Artist 1", "Album 1")),
            Arguments.of("TYPE=SNG|TITLE Track 1", new Track("Track 1", null, null)),
            Arguments.of("TYPE=SNG|ARTIST Artist 1", new Track(null, "Artist 1", null)),
            Arguments.of("TYPE=SNG|TITLE|ARTIST Artist 1|ALBUM ", new Track(null, "Artist 1", null)),
            Arguments.of("TYPE=SNG|TITLE   Track 1  |ARTIST   ", new Track("Track 1", null, null)),
            Arguments.of("TYPE=SNG|TITLE |TITLE Track 2|TITLE Track 3|ARTIST Artist 1|ARTIST Artist 2",
                new Track("Track 2", "Artist 1", null)),
            Arguments.of("|||TYPE=SNG||TITLE Track 1|||", new Track("Track 1", null, null)),
            Arguments.of("TYPE=SNG|TITLE Artist - Track 1", new Track("Artist - Track 1", null, null)),
            Arguments.of("TYPE=SNG|TITLE ZPSTR_CONNECTING|ARTIST $(x:y)Artist 1",
                new Track(null, "x:y)Artist 1", null)),
            Arguments.of("TYPE=SNG|TITLES No|TITLE Track 1", new Track("Track 1", null, null)));
    }

    @ParameterizedTest
    @MethodSource("fields")
    void aListOfFieldsGivesTitleArtistAndAlbum(String text, Track expected) throws Exception {
        assertThat(track(text)).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"TYPE=SNG|TITLE|ARTIST|ALBUM", "TYPE=SNG|TITLE |ARTIST "})
    void fieldsThatSayNothingAreNoTrack(String text) throws Exception {
        assertThat(track(text)).isNull();
    }

    /** Each keeps the meaning it had: a line, here with no " - " to split it at. */
    @ParameterizedTest
    @ValueSource(strings = {
        "Track 1 | Live", "A|B|C", "TITLE Track 1|ARTIST Artist 1", "TYPE=SNG", "TYPE=SNG|ALBUM Album 1",
        "TYPE=SNG |TITLE Track 1", " x|type=sng|TITLE Track 1", "TYPE=SNGX|TITLE Track 1", "TYPE=ADV|TITLE Track 1",
        "TYPE=SNG|TITLES Track 1|ARTISTE Artist 1", "xTYPE=SNG|TITLE Track 1", "TYPE=SNG TITLE Track 1"})
    void anyOtherTextIsALineAsBefore(String text) throws Exception {
        assertThat(track(text)).isEqualTo(new Track(text.strip(), null, "Album 9"));
    }

    @Test
    void aLineWithABarIsStillSplitIntoArtistAndTitle() throws Exception {
        assertThat(track("Artist 1 | Live - Track 1 | Live"))
            .isEqualTo(new Track("Track 1 | Live", "Artist 1 | Live", "Album 9"));
    }

    @Test
    void valuesAreReadFromTheWholeTextAndEachIsCutToTheLimit() throws Exception {
        String noise = "n".repeat(300);
        String longTitle = "t".repeat(250);

        assertThat(track(noise + "|TYPE=SNG|TITLE " + longTitle + "|ARTIST Artist 1"))
            .isEqualTo(new Track("t".repeat(200), "Artist 1", null));
    }

    @Test
    void aLongLineIsCutAsBefore() throws Exception {
        String line = "a|".repeat(150);

        assertThat(track(line)).isEqualTo(new Track(line.substring(0, 200), null, "Album 9"));
    }

    /** Every text of up to four of these pieces, so that no arrangement of them can fail. */
    @Test
    void noArrangementOfTheFieldsThrows() {
        List<String> pieces = List.of("", "|", "TYPE=SNG", "TITLE", "TITLE ", "TITLE x", "ARTIST", "ALBUM ", " - ",
            "ZPSTR_", "$(", " ", "x".repeat(201));
        List<String> texts = new ArrayList<>(List.of(""));
        for (int length = 0; length < 4; length++) {
            texts = texts.stream()
                .flatMap(start -> pieces.stream().map(piece -> start + (start.isEmpty() ? "" : "|") + piece))
                .toList();
            for (String text : texts) {
                assertThatCode(() -> track(text)).as(text).doesNotThrowAnyException();
            }
        }
    }
}
