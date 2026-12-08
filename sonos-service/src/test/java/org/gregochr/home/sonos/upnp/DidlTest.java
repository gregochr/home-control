package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.StreamTarget;
import org.gregochr.home.sonos.device.Track;
import org.gregochr.home.sonos.testing.BrokenWriter;
import org.gregochr.home.sonos.testing.Fixtures;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class DidlTest {

    private static final String DIDL_START = "<DIDL-Lite xmlns:dc=\"http://purl.org/dc/elements/1.1/\" "
        + "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\" "
        + "xmlns:r=\"urn:schemas-rinconnetworks-com:metadata-1-0/\" "
        + "xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\">";

    private static Rejection rejection(ThrowingCall call) {
        return assertThrows(XmlRejectedException.class, call::run).rejection();
    }

    @FunctionalInterface
    private interface ThrowingCall {
        void run() throws Exception;
    }

    private static String titled(String tag, String text) {
        return "<" + tag + ">" + text + "</" + tag + ">";
    }

    private static String item(String body) {
        return DIDL_START + "<item id=\"1\" parentID=\"0\" restricted=\"true\">" + body + "</item></DIDL-Lite>";
    }

    private static BrowseParser.Page all() throws Exception {
        return BrowseParser.parse(Map.of("Result", Fixtures.text("browse/favourites-all.xml"),
            "NumberReturned", "19", "TotalMatches", "19"));
    }

    static Stream<Arguments> schemeRows() {
        return Stream.of(
            Arguments.of("Favourite 1", "x-sonosapi-stream:s0000?sid=254&flags=8224&sn=1", FavouriteType.INSTANT_PLAY),
            Arguments.of("Favourite 2", "x-sonosapi-radio:ST%3a0000000000?sid=236&flags=8296&sn=1",
                FavouriteType.INSTANT_PLAY),
            Arguments.of("Favourite 4", "x-rincon-mp3radio://stream.example.com/live", FavouriteType.INSTANT_PLAY),
            Arguments.of("Favourite 5", "aac://stream.example.com/live", FavouriteType.INSTANT_PLAY),
            Arguments.of("Favourite 6", "hls-radio://stream.example.com/live.m3u8", FavouriteType.INSTANT_PLAY),
            Arguments.of("Favourite 7", "x-rincon-stream:RINCON_00000000000201400", FavouriteType.INSTANT_PLAY),
            Arguments.of("Favourite 8", "x-sonos-htastream:RINCON_00000000000301400:spdif",
                FavouriteType.INSTANT_PLAY),
            Arguments.of("Favourite 11", "file:///jffs/settings/savedqueues.rsq#3", FavouriteType.INSTANT_PLAY));
    }

    @Test
    void aFavouriteWithAnUnknownSchemeKeepsItsUriButIsNotPlayable() throws Exception {
        Favourite favourite = all().favourites().stream().filter(f -> f.title().equals("Favourite 15")).findFirst()
            .orElseThrow();

        assertThat(favourite.uri()).isEqualTo("x-unknown-scheme:0000");
        assertThat(favourite.playable()).isFalse();
        assertThat(favourite.unplayableReason()).contains("no-playable-uri");
    }

    @ParameterizedTest
    @MethodSource("schemeRows")
    void eachSchemeRowKeepsItsUriVerbatimAndIsPlayable(String title, String uri, FavouriteType type)
        throws Exception {
        Favourite favourite = all().favourites().stream().filter(f -> f.title().equals(title)).findFirst()
            .orElseThrow();

        assertThat(favourite.uri()).isEqualTo(uri);
        assertThat(favourite.type()).isEqualTo(type);
        assertThat(favourite.playable()).isTrue();
        assertThat(favourite.metadata()).startsWith("<DIDL-Lite");
    }

    @Test
    void theMetadataClassComesFromTheEmbeddedMetadata() throws Exception {
        Map<String, Favourite> byTitle = new java.util.HashMap<>();
        for (Favourite favourite : all().favourites()) {
            byTitle.put(favourite.title(), favourite);
        }

        assertThat(byTitle.get("Favourite 1").metadataClass())
            .isEqualTo("object.item.audioItem.audioBroadcast.#station");
        assertThat(byTitle.get("Favourite 9").metadataClass()).isEqualTo("object.container.playlistContainer");
        assertThat(byTitle.get("Favourite 10").metadataClass()).isEqualTo("object.container.person.musicArtist");
        assertThat(byTitle.get("Favourite 14").metadataClass()).isEqualTo("object.item.audioItem.musicTrack");
    }

    @Test
    void aFavouriteWithNoResHasNoUriAndAShortcutIsUnplayableWithAReason() throws Exception {
        List<Favourite> favourites = all().favourites();
        Favourite noRes = favourites.get(15);
        Favourite shortcut = favourites.get(17);

        assertThat(favourites).hasSize(19);
        assertThat(noRes.title()).isEqualTo("Favourite 16");
        assertThat(noRes.uri()).isNull();
        assertThat(shortcut.type()).isEqualTo(FavouriteType.SHORTCUT);
        assertThat(shortcut.playable()).isFalse();
        assertThat(shortcut.unplayableReason()).contains("no-playable-uri");
    }

    @Test
    void aTitleWithMarkupCharactersIsUnescapedOnce() throws Exception {
        assertThat(all().favourites().get(18).title()).isEqualTo("Favourite 19 & < ]]>");
    }

    @Test
    void aPageCarriesItsCountsAndItsFavourites() throws Exception {
        BrowseParser.Page page = BrowseParser.parse(Map.of("Result", Fixtures.text("browse/favourites-page1.xml"),
            "NumberReturned", " 2 ", "TotalMatches", "3"));

        assertThat(page.favourites()).extracting(Favourite::title).containsExactly("Favourite 1", "Favourite 2");
        assertThat(page.numberReturned()).isEqualTo(2);
        assertThat(page.totalMatches()).isEqualTo(3);
    }

    @Test
    void aPageWithoutAResultOrWithBadCountsIsRejected() {
        assertThat(rejection(() -> BrowseParser.parse(Map.of("NumberReturned", "0", "TotalMatches", "0"))))
            .isEqualTo(Rejection.UNEXPECTED_STRUCTURE);
        for (String bad : new String[] {"x", "-1", ""}) {
            assertThat(rejection(() -> BrowseParser.parse(Map.of("Result", item(""), "NumberReturned", bad,
                "TotalMatches", "0")))).isEqualTo(Rejection.UNEXPECTED_STRUCTURE);
            assertThat(rejection(() -> BrowseParser.parse(Map.of("Result", item(""), "NumberReturned", "0",
                "TotalMatches", bad)))).isEqualTo(Rejection.UNEXPECTED_STRUCTURE);
        }
        assertThat(rejection(() -> BrowseParser.parse(Map.of("Result", item(""), "TotalMatches", "0"))))
            .isEqualTo(Rejection.UNEXPECTED_STRUCTURE);
    }

    @Test
    void anItemWithNoIdIsSkippedAndOneWithNoTitleHasAnEmptyTitle() throws Exception {
        String didl = DIDL_START + "<item parentID=\"0\"><dc:title>Track 1</dc:title></item>"
            + "<item id=\"FV:2/1\"><res>x-rincon-mp3radio://stream.example.com/live</res></item></DIDL-Lite>";

        BrowseParser.Page page = BrowseParser.parse(Map.of("Result", didl, "NumberReturned", "2",
            "TotalMatches", "2"));

        assertThat(page.favourites()).hasSize(1);
        assertThat(page.favourites().get(0).title()).isEmpty();
        assertThat(page.favourites().get(0).metadataClass()).isNull();
        assertThat(page.favourites().get(0).metadata()).isNull();
    }

    @Test
    void anUnreadableResMdCostsOnlyThatFavourite() throws Exception {
        String didl = DIDL_START
            + "<item id=\"FV:2/1\">" + titled("dc:title", "Track 1") + "<res>aac://stream.example.com/a</res>"
            + titled("r:resMD", "&lt;other/&gt;") + "</item>"
            + "<item id=\"FV:2/2\">" + titled("dc:title", "Track 2") + "<res>aac://stream.example.com/b</res>"
            + titled("r:resMD", "&lt;DIDL-Lite") + "</item>"
            + "<item id=\"FV:2/3\">" + titled("dc:title", "Track 3") + "<res>aac://stream.example.com/c</res>"
            + "</item></DIDL-Lite>";

        List<Favourite> favourites = BrowseParser.parse(Map.of("Result", didl, "NumberReturned", "3",
            "TotalMatches", "3")).favourites();

        assertThat(favourites).extracting(Favourite::title).containsExactly("Track 1", "Track 2", "Track 3");
        assertThat(favourites.get(0).metadataClass()).isNull();
        assertThat(favourites.get(0).unplayableReason()).contains("unreadable-metadata");
        assertThat(favourites.get(1).unplayableReason()).contains("unreadable-metadata");
        assertThat(favourites.get(2).unplayableReason()).isEmpty();
        assertThat(favourites.get(2).uri()).isEqualTo("aac://stream.example.com/c");
    }

    @Test
    void metadataThatIsNotDidlIsRejected() {
        assertThat(rejection(() -> DidlParser.track("<other/>"))).isEqualTo(Rejection.UNEXPECTED_STRUCTURE);
        assertThat(rejection(() -> DidlParser.classOf("<other/>"))).isEqualTo(Rejection.UNEXPECTED_STRUCTURE);
        assertThat(rejection(() -> DidlParser.items("<DIDL-Lite"))).isEqualTo(Rejection.MALFORMED);
    }

    @Test
    void anOrdinaryTrackUsesTitleCreatorAndAlbum() throws Exception {
        String didl = item("<dc:title>Track 1</dc:title><dc:creator>Artist 1</dc:creator>"
            + "<upnp:album>Album 1</upnp:album><upnp:class>object.item.audioItem.musicTrack</upnp:class>");

        assertThat(DidlParser.track(didl)).contains(new Track("Track 1", "Artist 1", "Album 1"));
        assertThat(DidlParser.classOf(didl)).contains("object.item.audioItem.musicTrack");
    }

    @Test
    void streamContentSplitsOnItsFirstSeparatorOnly() throws Exception {
        assertThat(DidlParser.track(item(titled("r:streamContent", "Artist 1 - Track 1 - Live"))))
            .contains(new Track("Track 1 - Live", "Artist 1", null));
        assertThat(DidlParser.track(item(titled("r:streamContent", "Track 1"))))
            .contains(new Track("Track 1", null, null));
        assertThat(DidlParser.track(item(titled("r:streamContent", "- Track 1"))))
            .contains(new Track("- Track 1", null, null));
    }

    @Test
    void placeholdersAndEmptyTextAreAbsent() throws Exception {
        assertThat(DidlParser.track(item(titled("r:streamContent", "ZPSTR_CONNECTING")))).isEmpty();
        assertThat(DidlParser.track(item(titled("dc:title", "ZPSTR_BUFFERING")))).isEmpty();
        assertThat(DidlParser.track(item(titled("dc:title", "  ")))).isEmpty();
        assertThat(DidlParser.track(DIDL_START + "</DIDL-Lite>")).isEmpty();
        assertThat(DidlParser.track(item(titled("dc:title", "NOT_IMPLEMENTED"))).map(Track::title))
            .contains("NOT_IMPLEMENTED");
    }

    @Test
    void trackTextIsCleanedAndCut() throws Exception {
        Track track = DidlParser.track(item(titled("dc:title", "x".repeat(300)))).orElseThrow();

        assertThat(track.title()).hasSize(200);
    }

    @Test
    void anItemExposesItsPartsButPrintsOnlyItsType() throws Exception {
        List<DidlItem> items = DidlParser.items(Fixtures.text("browse/favourites-page1.xml"));

        assertThat(items).hasSize(2);
        assertThat(items.get(0).id()).isEqualTo("FV:2/1");
        assertThat(items.get(0).type()).isNull();
        assertThat(items.get(1).type()).isEqualTo("instantPlay");
        assertThat(items.get(1).toString()).isEqualTo("DidlItem[type=instantPlay]");
        assertThat(items.get(1).toString()).doesNotContain("x-sonos").doesNotContain("Favourite");
    }

    @Test
    void aStreamIsWrittenAsTheDidlSonosExpects() {
        String didl = DidlWriter.stream(new StreamTarget("x-rincon-mp3radio://stream.example.com/live", "Track 1"));

        assertThat(didl).isEqualTo(DIDL_START.replace("<DIDL-Lite xmlns:dc=\"http://purl.org/dc/elements/1.1/\" "
            + "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\" "
            + "xmlns:r=\"urn:schemas-rinconnetworks-com:metadata-1-0/\" "
            + "xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\">", "<DIDL-Lite "
            + "xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" "
            + "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" "
            + "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\" "
            + "xmlns:r=\"urn:schemas-rinconnetworks-com:metadata-1-0/\">")
            + "<item id=\"R:0/0/0\" parentID=\"R:0/0\" restricted=\"true\"><dc:title>Track 1</dc:title>"
            + "<upnp:class>object.item.audioItem.audioBroadcast</upnp:class>"
            + "<res protocolInfo=\"http-get:*:audio/mpeg:*\">x-rincon-mp3radio://stream.example.com/live</res>"
            + "<desc id=\"cdudn\" nameSpace=\"urn:schemas-rinconnetworks-com:metadata-1-0/\">SA_RINCON65031_</desc>"
            + "</item></DIDL-Lite>");
    }

    @Test
    void aWritingFailureIsReportedAndNeverSwallowed() {
        StreamTarget stream = new StreamTarget("aac://stream.example.com/live", "Track 1");

        assertThatThrownBy(() -> DidlWriter.write(stream, new BrokenWriter()))
            .isInstanceOf(IllegalStateException.class).hasMessage("The DIDL could not be written")
            .hasCauseInstanceOf(javax.xml.stream.XMLStreamException.class);
    }

    @Test
    void aTrackNeedsOnlyOneOfTitleCreatorOrAlbum() throws Exception {
        assertThat(DidlParser.track(item(titled("dc:creator", "Artist 1"))))
            .contains(new Track(null, "Artist 1", null));
        assertThat(DidlParser.track(item(titled("upnp:album", "Album 1")))).contains(new Track(null, null, "Album 1"));
        assertThat(DidlParser.track(item(titled("dc:title", "Track 1")))).contains(new Track("Track 1", null, null));
    }

    @Test
    void containersAreItemsToo() throws Exception {
        String didl = DIDL_START + "<container id=\"Q:0\">" + titled("dc:title", "Track 1") + "</container>"
            + "<other id=\"x\"/></DIDL-Lite>";

        assertThat(DidlParser.items(didl)).extracting(DidlItem::id).containsExactly("Q:0");
    }

    @Test
    void aSplitThatLeavesNoTitleKeepsTheWholeText() throws Exception {
        assertThat(DidlParser.track(item(titled("r:streamContent", "Artist 1 - ZPSTR_X"))))
            .contains(new Track("Artist 1 - ZPSTR_X", null, null));
    }

    @Test
    void aStreamWithAnotherSchemeGetsTheGenericProtocolInfo() {
        assertThat(DidlWriter.stream(new StreamTarget("aac://stream.example.com/live", "Track 1")))
            .contains("protocolInfo=\"http-get:*:*:*\"");
    }

    @Test
    void aWrittenStreamReadsBackWithItsHostileTextIntact() throws Exception {
        String title = "a & b < c > d \" e ' f ]]> g é中";
        String uri = "x-rincon-mp3radio://stream.example.com/live?a=1&b=2";

        String didl = DidlWriter.stream(new StreamTarget(uri, title));

        List<DidlItem> items = DidlParser.items(didl);
        assertThat(items).hasSize(1);
        assertThat(items.get(0).title()).isEqualTo(title);
        assertThat(items.get(0).res()).isEqualTo(uri);
        assertThat(DidlParser.classOf(didl)).contains("object.item.audioItem.audioBroadcast");
    }

    @Test
    void aLongTitleIsCutBeforeItIsWritten() throws Exception {
        String didl = DidlWriter.stream(new StreamTarget("x-rincon-mp3radio://stream.example.com/live",
            "y".repeat(500)));

        assertThat(DidlParser.items(didl).get(0).title()).hasSize(200);
    }

    @Test
    void theEmbeddedMetadataOfAFavouriteSurvivesBeingPutInAnEnvelopeAndBack() throws Exception {
        Favourite favourite = all().favourites().get(0);

        String envelope = SoapEnvelopeWriter.write(Action.PLAY, List.of(new SoapArg("Meta", favourite.metadata())));

        assertThat(SecureXml.parse(envelope).descend("Body", "Play", "Meta").orElseThrow().text())
            .isEqualTo(favourite.metadata());
    }
}
