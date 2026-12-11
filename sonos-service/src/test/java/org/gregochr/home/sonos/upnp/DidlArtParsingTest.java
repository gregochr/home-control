package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.gregochr.home.sonos.device.ArtRef;
import org.gregochr.home.sonos.device.Track;
import org.gregochr.home.sonos.device.TrackState;
import org.junit.jupiter.api.Test;

/** The art reference a speaker's DIDL-Lite carries is read out beside the track, and never shown as track text. */
class DidlArtParsingTest {

    private static final String START = "<DIDL-Lite xmlns:dc=\"http://purl.org/dc/elements/1.1/\" "
        + "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\" "
        + "xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\">";
    private static final String END = "</DIDL-Lite>";

    private static String item(String body) {
        return START + "<item id=\"-1\">" + body + "</item>" + END;
    }

    @Test
    void aTrackWithArtCarriesItsReference() throws Exception {
        String didl = item("<dc:title>Track 1</dc:title><upnp:albumArtURI>/getaa?s=1&amp;u=x</upnp:albumArtURI>");

        assertThat(DidlParser.trackState(didl)).isEqualTo(new TrackState.Present(new Track("Track 1", null, null),
            new ArtRef("/getaa?s=1&u=x")));
    }

    @Test
    void theReferenceIsStrippedOfSurroundingWhitespace() throws Exception {
        assertThat(DidlParser.artOf(item("<upnp:albumArtURI>\n  /getaa?s=1  \n</upnp:albumArtURI>")))
            .isEqualTo(new ArtRef("/getaa?s=1"));
    }

    @Test
    void anAbsoluteReferenceIsKeptAsItIsForTheShapeRulesToJudge() throws Exception {
        assertThat(DidlParser.artOf(item("<upnp:albumArtURI>http://192.0.2.7:1400/getaa?s=1</upnp:albumArtURI>")))
            .isEqualTo(new ArtRef("http://192.0.2.7:1400/getaa?s=1"));
    }

    @Test
    void aTrackWithoutArtCarriesNoReference() throws Exception {
        assertThat(DidlParser.trackState(item("<dc:title>Track 1</dc:title>")))
            .isEqualTo(new TrackState.Present(new Track("Track 1", null, null), null));
        assertThat(DidlParser.artOf(item("<dc:title>Track 1</dc:title>"))).isNull();
    }

    @Test
    void anEmptyReferenceIsNoReference() throws Exception {
        assertThat(DidlParser.artOf(item("<upnp:albumArtURI>  </upnp:albumArtURI>"))).isNull();
    }

    @Test
    void nothingToReadIsNoReference() throws Exception {
        assertThat(DidlParser.artOf(null)).isNull();
        assertThat(DidlParser.artOf("")).isNull();
        assertThat(DidlParser.artOf("   ")).isNull();
        assertThat(DidlParser.artOf(START + END)).isNull();
    }

    @Test
    void textThatIsNotXmlIsNoReferenceAndCostsNothingElse() throws Exception {
        assertThat(DidlParser.artOf("<DIDL-Lite")).isNull();
        assertThat(DidlParser.artOf("not xml")).isNull();
    }

    @Test
    void aDocumentWithAnEntityIsAnAttackAndIsRethrownNotSwallowed() {
        String attack = "<?xml version=\"1.0\"?><!DOCTYPE x [<!ENTITY a \"b\">]>" + START
            + "<item id=\"-1\"><upnp:albumArtURI>/getaa?s=1</upnp:albumArtURI></item>" + END;

        assertThatThrownBy(() -> DidlParser.artOf(attack)).isInstanceOf(XmlRejectedException.class);
    }

    @Test
    void theArtIsNotPartOfTheTrackText() throws Exception {
        TrackState state = DidlParser.trackState(item("<dc:title>Track 1</dc:title>"
            + "<upnp:albumArtURI>/getaa?s=secret</upnp:albumArtURI>"));

        assertThat(((TrackState.Present) state).track()).isEqualTo(new Track("Track 1", null, null));
        assertThat(((TrackState.Present) state).track().toString()).doesNotContain("secret");
    }
}
