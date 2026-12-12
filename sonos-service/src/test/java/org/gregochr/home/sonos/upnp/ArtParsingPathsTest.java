package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.gregochr.home.sonos.device.ArtRef;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.CallsHarness;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Where an art reference enters the service besides a track: a favourite's {@code albumArtURI}, and the
 * {@code AVTransportURIMetaData} of an event and of a {@code GetMediaInfo} read. Art is optional there, so a
 * document that is hostile or unreadable names no art and costs the event or the read nothing else.
 */
class ArtParsingPathsTest {

    private static final String START = "<DIDL-Lite xmlns:dc=\"http://purl.org/dc/elements/1.1/\" "
        + "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\" "
        + "xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\">";
    private static final String END = "</DIDL-Lite>";
    private static final String PATH = "/getaa?s=1&u=lounge";
    private static final String STATION = START + "<item id=\"-1\"><dc:title>Track 1</dc:title>"
        + "<upnp:class>object.item.audioItem.audioBroadcast</upnp:class>"
        + "<upnp:albumArtURI>/getaa?s=1&amp;u=lounge</upnp:albumArtURI></item>" + END;
    private static final String WITH_ENTITY = "<?xml version=\"1.0\"?><!DOCTYPE x [<!ENTITY a \"b\">]>" + STATION;
    private static final String TOO_DEEP = START + "<item id=\"-1\">" + "<x>".repeat(500) + "</x>".repeat(500)
        + "</item>" + END;
    private static final String AV_URI = "x-rincon-stream:RINCON_00000000000201400";

    private final LastChangeParser parser = new LastChangeParser(new TransportStates());
    private CallsHarness harness;
    private SonosCalls calls;

    @BeforeEach
    void start() {
        harness = new CallsHarness();
        calls = harness.calls();
    }

    @AfterEach
    void stop() {
        harness.close();
    }

    private static String event(String didl) {
        return "<Event><InstanceID val='0'><TransportState val='PLAYING'/><Volume channel='Master' val='31'/>"
            + "<AVTransportURI val=\"" + AV_URI + "\"/><AVTransportURIMetaData val=\""
            + SoapAnswers.attribute(didl) + "\"/></InstanceID></Event>";
    }

    private static String mediaInfo(String didl) {
        return SoapAnswers.response("GetMediaInfo", "AVTransport",
            "<CurrentURI>" + AV_URI + "</CurrentURI><CurrentURIMetaData>" + SoapAnswers.escape(didl)
                + "</CurrentURIMetaData>");
    }

    private PlayerReport read() {
        CallResult<PlayerReport> result = calls.mediaInfo(CallsHarness.PLAYER, harness.later());
        assertThat(result).isInstanceOf(CallResult.Ok.class);
        return ((CallResult.Ok<PlayerReport>) result).value();
    }

    @Test
    void aFavouriteCarriesItsArtWhetherRelativeAbsoluteOrAbsent() throws Exception {
        String didl = Fixtures.text("browse/favourites-all.xml")
            .replace("<dc:title>Favourite 1</dc:title><upnp:class>object.itemobject.item.sonos-favorite",
                "<dc:title>Favourite 1</dc:title><upnp:albumArtURI>/getaa?s=1&amp;u=fav1</upnp:albumArtURI>"
                    + "<upnp:class>object.itemobject.item.sonos-favorite")
            .replace("<dc:title>Favourite 2</dc:title><upnp:class>object.itemobject.item.sonos-favorite",
                "<dc:title>Favourite 2</dc:title><upnp:albumArtURI>http:" + "//example.com/art.png"
                    + "</upnp:albumArtURI><upnp:class>object.itemobject.item.sonos-favorite");

        List<Favourite> favourites = BrowseParser.parse(Map.of("Result", didl, "NumberReturned", "19",
            "TotalMatches", "19")).favourites();

        assertThat(favourites.get(0).artUri()).isEqualTo("/getaa?s=1&u=fav1");
        assertThat(favourites.get(1).artUri()).isEqualTo("http:" + "//example.com/art.png");
        assertThat(favourites.get(2).artUri()).isNull();
    }

    @Test
    void anEventCarriesTheArtOfItsAvTransportMetadata() throws Exception {
        PlayerReport report = parser.parse(event(STATION));

        assertThat(report.avTransportArt()).isEqualTo(new ArtRef(PATH));
        assertThat(report.avTransportMetadata()).isEqualTo(STATION);
    }

    @Test
    void anEventWhoseMetadataNamesNoArtOrIsBlankCarriesNone() throws Exception {
        assertThat(parser.parse(event(STATION.replace("<upnp:albumArtURI>/getaa?s=1&amp;u=lounge</upnp:albumArtURI>",
            ""))).avTransportArt()).isNull();
        assertThat(parser.parse(event(" ")).avTransportArt()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"WITH_ENTITY", "TOO_DEEP", "NOT_XML"})
    void anEventWhoseMetadataIsHostileOrUnreadableNamesNoArtAndStillAppliesEverythingElse(String which)
        throws Exception {
        String hostile = switch (which) {
            case "WITH_ENTITY" -> WITH_ENTITY;
            case "TOO_DEEP" -> TOO_DEEP;
            default -> "<DIDL-Lite";
        };

        PlayerReport report = parser.parse(event(hostile));

        assertThat(report.avTransportArt()).isNull();
        assertThat(report.transport()).isEqualTo(TransportState.PLAYING);
        assertThat(report.volume()).isEqualTo(31);
        assertThat(report.avTransportUri()).isEqualTo(AV_URI);
    }

    @Test
    void aMediaInfoReadCarriesTheArtOfItsMetadata() {
        harness.speaker().answer("GetMediaInfo", mediaInfo(STATION));

        PlayerReport report = read();

        assertThat(report.avTransportArt()).isEqualTo(new ArtRef(PATH));
        assertThat(report.avTransportUri()).isEqualTo(AV_URI);
    }

    @Test
    void aMediaInfoReadWithBlankOrNoMetadataCarriesNoArt() {
        harness.speaker().answer("GetMediaInfo", mediaInfo(" "));
        assertThat(read().avTransportArt()).isNull();

        harness.speaker().answer("GetMediaInfo", SoapAnswers.response("GetMediaInfo", "AVTransport",
            "<CurrentURI>" + AV_URI + "</CurrentURI>"));
        assertThat(read().avTransportArt()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"WITH_ENTITY", "TOO_DEEP", "NOT_XML"})
    void aMediaInfoReadWhoseMetadataIsHostileStillSucceedsWithNoArt(String which) {
        String hostile = switch (which) {
            case "WITH_ENTITY" -> WITH_ENTITY;
            case "TOO_DEEP" -> TOO_DEEP;
            default -> "<DIDL-Lite";
        };
        harness.speaker().answer("GetMediaInfo", mediaInfo(hostile));

        PlayerReport report = read();

        assertThat(report.avTransportArt()).isNull();
        assertThat(report.avTransportUri()).isEqualTo(AV_URI);
        assertThat(report.avTransportMetadata()).isEqualTo(hostile);
    }
}
