package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.Track;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.Fixtures;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EventParsersTest {

    private final LastChangeParser parser = new LastChangeParser(new TransportStates());

    @TempDir
    Path directory;

    private PlayerReport report(String name) throws Exception {
        return parser.parse(Fixtures.text("lastchange/" + name + ".xml"));
    }

    private static String event(String variables) {
        return "<Event><InstanceID val='0'>" + variables + "</InstanceID></Event>";
    }

    private static Rejection rejection(ThrowingCall call) {
        return assertThrows(XmlRejectedException.class, call::run).rejection();
    }

    @FunctionalInterface
    private interface ThrowingCall {
        void run() throws Exception;
    }

    @Test
    void queuePlaybackCarriesTheTrackTheUriAndTheEnqueuedMetadata() throws Exception {
        PlayerReport report = report("avtransport-queue");

        assertThat(report.transport()).isEqualTo(TransportState.PLAYING);
        assertThat(report.avTransportUri()).isEqualTo("x-rincon-queue:" + "RINCON_00000000000101400#0");
        assertThat(report.source()).isEqualTo(SourceKind.QUEUE);
        assertThat(report.currentTrackUri()).startsWith("x-sonos-" + "http:track%3a").contains("&sn=1");
        assertThat(report.track()).isEqualTo(new Track("Track 1", "Artist 1", "Album 1"));
        assertThat(report.enqueuedMetadata()).startsWith("<DIDL-Lite").contains("Favourite 1");
        assertThat(report.volume()).isNull();
    }

    @Test
    void radioTakesItsTrackFromStreamContent() throws Exception {
        PlayerReport report = report("avtransport-radio");

        assertThat(report.source()).isEqualTo(SourceKind.RADIO);
        assertThat(report.track()).isEqualTo(new Track("Track 1", "Artist 1", null));
    }

    @Test
    void aConnectingPlaceholderIsAbsentSoTheStationTitleShows() throws Exception {
        PlayerReport report = report("avtransport-radio-connecting");

        assertThat(report.transport()).isEqualTo(TransportState.TRANSITIONING);
        assertThat(report.track()).isEqualTo(new Track("Favourite 2", null, null));
    }

    @Test
    void tvHasNoTrackAndIsATvSource() throws Exception {
        PlayerReport report = report("avtransport-tv");

        assertThat(report.source()).isEqualTo(SourceKind.TV);
        assertThat(report.track()).isNull();
    }

    @Test
    void lineInIsALineInEvenWhenTheMetadataIsNotImplemented() throws Exception {
        PlayerReport report = report("avtransport-linein");

        assertThat(report.source()).isEqualTo(SourceKind.LINEIN);
        assertThat(report.track()).isNull();
    }

    @Test
    void airplayIsAnAirplaySource() throws Exception {
        assertThat(report("avtransport-airplay").source()).isEqualTo(SourceKind.AIRPLAY);
    }

    @Test
    void aGroupMemberIsAMemberAndPausedPlaybackIsPaused() throws Exception {
        PlayerReport report = report("avtransport-member");

        assertThat(report.source()).isEqualTo(SourceKind.MEMBER);
        assertThat(report.transport()).isEqualTo(TransportState.PAUSED);
    }

    @Test
    void renderingControlReadsTheMasterVolumeOnly() throws Exception {
        PlayerReport report = report("rendering-volume");

        assertThat(report.volume()).isEqualTo(25);
        assertThat(report.muted()).isNull();
        assertThat(report.transport()).isNull();
        assertThat(report.source()).isNull();
    }

    @Test
    void renderingControlReadsTheMasterMuteOnly() throws Exception {
        assertThat(report("rendering-mute").muted()).isTrue();
    }

    @Test
    void renderingControlReadsFixedOutput() throws Exception {
        assertThat(report("rendering-fixed").fixedVolume()).isTrue();
    }

    @Test
    void volumesAtTheEdgesAreKeptAndOthersAreIgnored() throws Exception {
        assertThat(parser.parse(event("<Volume channel='Master' val='0'/>")).volume()).isZero();
        assertThat(parser.parse(event("<Volume channel='Master' val='100'/>")).volume()).isEqualTo(100);
        assertThat(parser.parse(event("<Volume channel='Master' val='101'/>")).volume()).isNull();
        assertThat(parser.parse(event("<Volume channel='Master' val='-1'/>")).volume()).isNull();
        assertThat(parser.parse(event("<Volume channel='Master' val='loud'/>")).volume()).isNull();
        assertThat(parser.parse(event("<Volume val='5'/>")).volume()).isNull();
        assertThat(parser.parse(event("<Volume channel='Master'/>")).volume()).isNull();
    }

    @Test
    void flagsAreZeroOrOneAndNothingElse() throws Exception {
        assertThat(parser.parse(event("<Mute channel='Master' val='0'/>")).muted()).isFalse();
        assertThat(parser.parse(event("<Mute channel='Master' val='2'/>")).muted()).isNull();
        assertThat(parser.parse(event("<Mute channel='LF' val='1'/>")).muted()).isNull();
        assertThat(parser.parse(event("<OutputFixed val='0'/>")).fixedVolume()).isFalse();
        assertThat(parser.parse(event("<OutputFixed val='maybe'/>")).fixedVolume()).isNull();
    }

    @Test
    void anUnknownVariableAndABlankEnqueuedMetadataAreIgnored() throws Exception {
        PlayerReport report = parser.parse(event("<Banana val='1'/><EnqueuedTransportURIMetaData val=' '/>"
            + "<TransportState val='SURPRISE'/>"));

        assertThat(report.enqueuedMetadata()).isNull();
        assertThat(report.transport()).isEqualTo(TransportState.STOPPED);
    }

    @Test
    void anEventWithNoInstanceIsRejectedAndSoIsAnAttackInsideTheTrackMetadata() {
        assertThat(rejection(() -> parser.parse("<Event/>"))).isEqualTo(Rejection.UNEXPECTED_STRUCTURE);

        String attack = Fixtures.attack("attacks/xxe-external-entity.xml", directory.resolve("canary.txt"));
        String escaped = attack.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;");
        assertThat(rejection(() -> parser.parse(event("<CurrentTrackMetaData val='" + escaped + "'/>"))))
            .isEqualTo(Rejection.DTD);
    }

    @Test
    void trackMetadataThatIsNotDidlIsRejected() {
        assertThat(rejection(() -> parser.parse(event("<CurrentTrackMetaData val='&lt;other/&gt;'/>"))))
            .isEqualTo(Rejection.UNEXPECTED_STRUCTURE);
    }

    @Test
    void aPropertySetGivesItsVariablesInOrderAndTheLastChangeParsesOnItsOwn() throws Exception {
        Map<String, String> properties =
            PropertySetParser.parse(Fixtures.text("propertyset/propertyset-lastchange.xml"));

        assertThat(properties.keySet()).containsExactly("LastChange");
        assertThat(parser.parse(properties.get("LastChange")).track())
            .isEqualTo(new Track("Track 1", "Artist 1", null));
    }

    @Test
    void aZoneGroupTopologyEventCarriesATopologyAndAnEmptyVariable() throws Exception {
        Map<String, String> properties =
            PropertySetParser.parse(Fixtures.text("propertyset/propertyset-zonegroup.xml"));

        assertThat(properties.keySet()).containsExactly("ZoneGroupState", "ThirdPartyMediaServersX");
        assertThat(properties.get("ThirdPartyMediaServersX")).isEmpty();
        assertThat(new ZoneGroupStateParser(SpeakerEndpointPolicy.production()).parse(properties.get("ZoneGroupState"))
            .players()).hasSize(2);
    }

    @Test
    void aContentDirectoryEventCarriesTheFavouritesUpdateIds() throws Exception {
        Map<String, String> properties =
            PropertySetParser.parse(Fixtures.text("propertyset/propertyset-contentdirectory.xml"));

        assertThat(properties).containsExactly(Map.entry("FavoritesUpdateID", "RINCON_00000000000101400,12"),
            Map.entry("ContainerUpdateIDs", "FV:2,12"));
    }

    @Test
    void aPropertySetKeepsTheFirstOfARepeatedVariableAndReadsSeveralPerProperty() throws Exception {
        Map<String, String> properties = PropertySetParser.parse("<e:propertyset xmlns:e='urn:x'><e:property>"
            + "<A>1</A><B>2</B></e:property><e:property><A>3</A></e:property></e:propertyset>");

        assertThat(properties).containsExactly(Map.entry("A", "1"), Map.entry("B", "2"));
    }

    @Test
    void aBodyThatIsNotAPropertySetIsRejected() {
        assertThat(rejection(() -> PropertySetParser.parse("<other/>"))).isEqualTo(Rejection.UNEXPECTED_STRUCTURE);
    }

    @Test
    void anAttackInsideAPropertySetIsRejectedAtTheOuterLayer() throws Exception {
        Path canary = Files.writeString(directory.resolve("canary.txt"), "secret");
        assertThat(rejection(() -> PropertySetParser.parse(Fixtures.attack("attacks/billion-laughs.xml", canary))))
            .isEqualTo(Rejection.DTD);
    }
}
