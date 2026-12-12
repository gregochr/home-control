package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetSocketAddress;
import java.util.List;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.BadReason;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.Reason;
import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.Track;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.CallsHarness;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SonosCallsTest {

    private static final PlayerId PLAYER = CallsHarness.PLAYER;
    private static final String SOAP_PLAY = "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" "
        + "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>";

    private CallsHarness harness;
    private FakeSpeaker speaker;
    private SonosCalls calls;

    @BeforeEach
    void start() {
        harness = new CallsHarness();
        speaker = harness.speaker();
        calls = harness.calls();
    }

    @AfterEach
    void stop() {
        harness.close();
    }

    private Deadline later() {
        return harness.later();
    }

    private static <T> T value(CallResult<T> result) {
        assertThat(result).isInstanceOf(CallResult.Ok.class);
        return ((CallResult.Ok<T>) result).value();
    }

    private String lastBody() throws InterruptedException {
        return speaker.awaitRequest().body();
    }

    private static String arguments(String action, String service, String inner) {
        return "<u:" + action + " xmlns:u=\"urn:schemas-upnp-org:service:" + service + ":1\">" + inner + "</u:"
            + action + ">";
    }

    @Test
    void playSendsInstanceZeroAndSpeedOne() throws Exception {
        speaker.answer("Play", Fixtures.text("soap/play-response.xml"));

        assertThat(calls.play(PLAYER, later())).isEqualTo(new CallResult.Ok<Void>(null));

        FakeSpeaker.Recorded request = speaker.awaitRequest();
        assertThat(request.path()).isEqualTo("/MediaRenderer/AVTransport/Control");
        assertThat(request.body()).isEqualTo(SOAP_PLAY + arguments("Play", "AVTransport",
            "<InstanceID>0</InstanceID><Speed>1</Speed>") + "</s:Body></s:Envelope>");
    }

    @Test
    void pauseNextAndPreviousSendInstanceZero() throws Exception {
        speaker.answer("Pause", Fixtures.text("soap/pause-response.xml"));
        speaker.answer("Next", Fixtures.text("soap/next-response.xml"));
        speaker.answer("Previous", Fixtures.text("soap/previous-response.xml"));

        assertThat(calls.pause(PLAYER, later())).isEqualTo(new CallResult.Ok<Void>(null));
        assertThat(calls.next(PLAYER, later())).isEqualTo(new CallResult.Ok<Void>(null));
        assertThat(calls.previous(PLAYER, later())).isEqualTo(new CallResult.Ok<Void>(null));

        for (String action : List.of("Pause", "Next", "Previous")) {
            assertThat(lastBody()).contains(arguments(action, "AVTransport", "<InstanceID>0</InstanceID>"));
        }
    }

    @Test
    void transportInfoGivesTheServicesWord() {
        speaker.answer("GetTransportInfo", Fixtures.text("soap/transport-info.xml"));

        assertThat(value(calls.transportInfo(PLAYER, later()))).isEqualTo(TransportState.PLAYING);
    }

    @Test
    void volumeIsReadFromTheMasterChannel() throws Exception {
        speaker.answer("GetVolume", Fixtures.text("soap/volume.xml"));

        assertThat(value(calls.volume(PLAYER, later()))).isEqualTo(25);

        assertThat(lastBody()).contains(arguments("GetVolume", "RenderingControl",
            "<InstanceID>0</InstanceID><Channel>Master</Channel>"));
    }

    @Test
    void aVolumeOutOfRangeOrNotANumberIsABadAnswer() {
        for (String bad : new String[] {"101", "-1", "loud", ""}) {
            speaker.answer("GetVolume", SoapAnswers.response("GetVolume", "RenderingControl",
                "<CurrentVolume>" + bad + "</CurrentVolume>"));
            assertThat(calls.volume(PLAYER, later()))
                .isEqualTo(new CallResult.BadAnswer<Integer>(Step.GET_VOLUME, BadReason.UNPARSEABLE));
        }
        speaker.answer("GetVolume", SoapAnswers.response("GetVolume", "RenderingControl", ""));
        assertThat(calls.volume(PLAYER, later()))
            .isEqualTo(new CallResult.BadAnswer<Integer>(Step.GET_VOLUME, BadReason.UNPARSEABLE));
        speaker.answer("GetVolume", SoapAnswers.response("GetVolume", "RenderingControl",
            "<CurrentVolume>0</CurrentVolume>"));
        assertThat(value(calls.volume(PLAYER, later()))).isZero();
        speaker.answer("GetVolume", SoapAnswers.response("GetVolume", "RenderingControl",
            "<CurrentVolume>100</CurrentVolume>"));
        assertThat(value(calls.volume(PLAYER, later()))).isEqualTo(100);
    }

    @Test
    void setVolumeSendsTheDesiredVolumeAndRefusesAnOutOfRangeOne() throws Exception {
        speaker.answer("SetVolume", Fixtures.text("soap/set-volume-response.xml"));

        assertThat(calls.setVolume(PLAYER, 30, later())).isEqualTo(new CallResult.Ok<Void>(null));
        assertThat(calls.setVolume(PLAYER, 0, later())).isEqualTo(new CallResult.Ok<Void>(null));
        assertThat(calls.setVolume(PLAYER, 100, later())).isEqualTo(new CallResult.Ok<Void>(null));

        assertThat(lastBody()).contains(arguments("SetVolume", "RenderingControl",
            "<InstanceID>0</InstanceID><Channel>Master</Channel><DesiredVolume>30</DesiredVolume>"));
        assertThatThrownBy(() -> calls.setVolume(PLAYER, -1, later())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> calls.setVolume(PLAYER, 101, later())).isInstanceOf(IllegalArgumentException.class);
        assertThat(speaker.requests()).hasSize(3);
    }

    @Test
    void setMuteSendsOneForMutedAndZeroForUnmutedToTheMasterChannel() throws Exception {
        speaker.answer("SetMute", Fixtures.text("soap/set-mute-response.xml"));

        assertThat(calls.setMute(PLAYER, true, later())).isEqualTo(new CallResult.Ok<Void>(null));
        assertThat(lastBody()).contains(arguments("SetMute", "RenderingControl",
            "<InstanceID>0</InstanceID><Channel>Master</Channel><DesiredMute>1</DesiredMute>"));
        assertThat(calls.setMute(PLAYER, false, later())).isEqualTo(new CallResult.Ok<Void>(null));
        assertThat(lastBody()).contains(arguments("SetMute", "RenderingControl",
            "<InstanceID>0</InstanceID><Channel>Master</Channel><DesiredMute>0</DesiredMute>"));
        assertThat(speaker.requests()).hasSize(2);
    }

    @Test
    void setMuteIsSentToTheRenderingControlServiceUnderItsOwnSoapAction() {
        speaker.answer("SetMute", Fixtures.text("soap/set-mute-response.xml"));

        calls.setMute(PLAYER, true, later());

        assertThat(speaker.requests()).singleElement().satisfies(request -> {
            assertThat(request.soapAction()).contains("urn:schemas-upnp-org:service:RenderingControl:1#SetMute");
            assertThat(request.path()).isEqualTo("/MediaRenderer/RenderingControl/Control");
        });
    }

    @Test
    void aFaultOnSetMuteIsARefusalAtTheSetMuteStep() {
        speaker.fail("SetMute", 500, Fixtures.text("soap/fault-701.xml"));

        assertThat(calls.setMute(PLAYER, true, later()))
            .isEqualTo(new CallResult.Refused<Void>(Refusal.NOT_AVAILABLE_NOW, 701, Step.SET_MUTE));
    }

    @Test
    void muteAndOutputFixedReadZeroOrOneOnly() {
        speaker.answer("GetMute", Fixtures.text("soap/mute.xml"));
        speaker.answer("GetOutputFixed", Fixtures.text("soap/output-fixed.xml"));

        assertThat(value(calls.mute(PLAYER, later()))).isTrue();
        assertThat(value(calls.outputFixed(PLAYER, later()))).isFalse();

        speaker.answer("GetMute", SoapAnswers.response("GetMute", "RenderingControl",
            "<CurrentMute>2</CurrentMute>"));
        assertThat(calls.mute(PLAYER, later()))
            .isEqualTo(new CallResult.BadAnswer<Boolean>(Step.GET_MUTE, BadReason.UNPARSEABLE));
        speaker.answer("GetMute", SoapAnswers.response("GetMute", "RenderingControl",
            "<CurrentMute>0</CurrentMute>"));
        assertThat(value(calls.mute(PLAYER, later()))).isFalse();
    }

    @Test
    void theHouseholdIdIsReadFromTheAddressAndCheckedForShape() throws Exception {
        speaker.answer("GetHouseholdID", Fixtures.text("soap/household-id.xml"));
        InetSocketAddress address = speaker.address();

        assertThat(value(calls.householdId(address, later()))).isEqualTo(FakeIds.HOUSEHOLD_1);
        assertThat(speaker.awaitRequest().path()).isEqualTo("/DeviceProperties/Control");

        speaker.answer("GetHouseholdID", SoapAnswers.response("GetHouseholdID", "DeviceProperties",
            "<CurrentHouseholdID>bad id!</CurrentHouseholdID>"));
        assertThat(calls.householdId(address, later()))
            .isEqualTo(new CallResult.BadAnswer<String>(Step.HOUSEHOLD_ID, BadReason.UNPARSEABLE));
    }

    @Test
    void theDeviceDescriptionIsFetchedByGetAndParsed() throws Exception {
        speaker.answer(FakeSpeaker.get("/xml/device_description.xml"), Fixtures.text("device-description.xml"));

        DeviceDescription description = value(calls.deviceDescription(speaker.address(), later()));

        assertThat(description.modelName()).isEqualTo("Fake Player One");
        assertThat(speaker.awaitRequest().method()).isEqualTo("GET");

        speaker.answer(FakeSpeaker.get("/xml/device_description.xml"), "<root/>");
        assertThat(calls.deviceDescription(speaker.address(), later())).isEqualTo(
            new CallResult.BadAnswer<DeviceDescription>(Step.DEVICE_DESCRIPTION, BadReason.UNPARSEABLE));
    }

    @Test
    void theModelIsTheDescriptionsModelNameAndAPlayerWithNoAddressIsUnreachable() throws Exception {
        speaker.answer(FakeSpeaker.get("/xml/device_description.xml"), Fixtures.text("device-description.xml"));

        assertThat(value(calls.model(PLAYER, later()))).isEqualTo("Fake Player One");
        assertThat(calls.model(FakeIds.player(2), later()))
            .isEqualTo(new CallResult.Unreachable<String>(Reason.NO_ROUTE, Step.DEVICE_DESCRIPTION));
    }

    @Test
    void theTopologyIsReadAndParsed() throws Exception {
        speaker.answer("GetZoneGroupState", Fixtures.text("soap/zone-group-state.xml"));

        Topology topology = value(calls.readTopology(PLAYER, later()));

        assertThat(topology.players()).hasSize(2);
        assertThat(speaker.awaitRequest().path()).isEqualTo("/ZoneGroupTopology/Control");

        speaker.answer("GetZoneGroupState", SoapAnswers.response("GetZoneGroupState", "ZoneGroupTopology", ""));
        assertThat(calls.readTopology(PLAYER, later())).isEqualTo(
            new CallResult.BadAnswer<Topology>(Step.READ_TOPOLOGY, BadReason.UNPARSEABLE));
    }

    @Test
    void mediaInfoGivesTheUriTheSourceAndTheMetadata() {
        speaker.answer("GetMediaInfo", Fixtures.text("soap/media-info.xml"));

        PlayerReport report = value(calls.mediaInfo(PLAYER, later()));

        assertThat(report.source()).isEqualTo(SourceKind.QUEUE);
        assertThat(report.avTransportUri()).startsWith("x-rincon-queue:");
        assertThat(report.avTransportMetadata()).startsWith("<DIDL-Lite");
        assertThat(report.enqueuedMetadata()).isNull();

        speaker.answer("GetMediaInfo", SoapAnswers.response("GetMediaInfo", "AVTransport",
            "<CurrentURI>x-rincon-stream:RINCON_00000000000201400</CurrentURI>"
            + "<CurrentURIMetaData> </CurrentURIMetaData>"));
        PlayerReport noMetadata = value(calls.mediaInfo(PLAYER, later()));
        assertThat(noMetadata.source()).isEqualTo(SourceKind.LINEIN);
        assertThat(noMetadata.avTransportMetadata()).isEmpty();
        assertThat(noMetadata.avTransportArt()).isNull();
        speaker.answer("GetMediaInfo", SoapAnswers.response("GetMediaInfo", "AVTransport",
            "<CurrentURI>x-rincon-stream:RINCON_00000000000201400</CurrentURI>"));
        assertThat(value(calls.mediaInfo(PLAYER, later())).avTransportMetadata()).isEmpty();
    }

    @Test
    void positionInfoGivesTheTrackUriAndTrackWhenTheMetadataIsDidl() {
        speaker.answer("GetPositionInfo", Fixtures.text("soap/position-info.xml"));

        PlayerReport report = value(calls.positionInfo(PLAYER, later()));

        assertThat(report.currentTrackUri()).startsWith("x-sonos-" + "http:");
        assertThat(report.track()).isEqualTo(new TrackState.Present(new Track("Track 1", "Artist 1", "Album 1")));

        speaker.answer("GetPositionInfo", SoapAnswers.response("GetPositionInfo", "AVTransport",
            "<TrackURI>x-rincon-stream:RINCON_00000000000201400</TrackURI>"
            + "<TrackMetaData>NOT_IMPLEMENTED</TrackMetaData>"));
        assertThat(value(calls.positionInfo(PLAYER, later())).track()).isEqualTo(TrackState.CLEARED);
        speaker.answer("GetPositionInfo", SoapAnswers.response("GetPositionInfo", "AVTransport",
            "<TrackURI>x-rincon-stream:RINCON_00000000000201400</TrackURI><TrackMetaData></TrackMetaData>"));
        assertThat(value(calls.positionInfo(PLAYER, later())).track()).isEqualTo(TrackState.CLEARED);
        speaker.answer("GetPositionInfo", SoapAnswers.response("GetPositionInfo", "AVTransport",
            "<TrackURI>x-rincon-stream:RINCON_00000000000201400</TrackURI>"));
        assertThat(value(calls.positionInfo(PLAYER, later())).track()).isEqualTo(TrackState.ABSENT);
    }

    @Test
    void anEventAndAFullReadOfTheSameAVTransportStateGiveEqualReports() throws Exception {
        speaker.answer("GetMediaInfo", Fixtures.text("soap/media-info.xml"));
        PlayerReport read = value(calls.mediaInfo(PLAYER, later()));

        PlayerReport event = new LastChangeParser(new TransportStates()).parse("<Event><InstanceID val=\"0\">"
            + "<AVTransportURI val=\"" + SoapAnswers.attribute(read.avTransportUri()) + "\"/>"
            + "<AVTransportURIMetaData val=\"" + SoapAnswers.attribute(read.avTransportMetadata()) + "\"/>"
            + "</InstanceID></Event>");

        assertThat(event).isEqualTo(read);
        assertThat(event.avTransportMetadata()).startsWith("<DIDL-Lite");
    }

    @Test
    void anEventAndAFullReadOfTheSameTrackGiveEqualReports() throws Exception {
        speaker.answer("GetPositionInfo", Fixtures.text("soap/position-info.xml"));
        PlayerReport read = value(calls.positionInfo(PLAYER, later()));
        String metadata = Fixtures.text("soap/position-info.xml");
        String escapedMetadata = metadata.substring(metadata.indexOf("<TrackMetaData>") + "<TrackMetaData>".length(),
            metadata.indexOf("</TrackMetaData>"));
        String didl = escapedMetadata.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
            .replace("&amp;", "&");

        PlayerReport event = new LastChangeParser(new TransportStates()).parse("<Event><InstanceID val=\"0\">"
            + "<CurrentTrackURI val=\"" + SoapAnswers.attribute(read.currentTrackUri()) + "\"/>"
            + "<CurrentTrackMetaData val=\"" + SoapAnswers.attribute(didl) + "\"/></InstanceID></Event>");

        assertThat(event).isEqualTo(read);
        assertThat(event.track()).isInstanceOf(TrackState.Present.class);
    }

    @Test
    void aPlayerWithNoAddressIsUnreachableAndNothingIsSent() {
        PlayerId unknown = FakeIds.player(2);

        assertThat(calls.play(unknown, later()))
            .isEqualTo(new CallResult.Unreachable<Void>(Reason.NO_ROUTE, Step.PLAY));
        assertThat(speaker.requests()).isEmpty();
    }

    @Test
    void aFaultFromTheSpeakerIsARefusal() {
        speaker.fail("Play", 500, Fixtures.text("soap/fault-714.xml"));

        assertThat(calls.play(PLAYER, later()))
            .isEqualTo(new CallResult.Refused<Void>(Refusal.UNPLAYABLE, 714, Step.PLAY));
    }
}
