package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetSocketAddress;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.BadReason;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.Reason;
import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SonosCallsTest {

    private static final PlayerId PLAYER = FakeIds.player(1);
    private static final String SOAP_PLAY = "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" "
        + "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>";

    private final Clock clock = Clock.systemUTC();
    private FakeSpeaker speaker;
    private SpeakerClient client;
    private SonosCalls calls;

    @BeforeEach
    void start() {
        speaker = FakeSpeaker.start();
        client = new SpeakerClient(clock, TestPatience.NETWORK, TestPatience.NETWORK, 1_000_000);
        calls = new SonosCalls(client, player -> player.equals(PLAYER) ? Optional.of(speaker.address())
            : Optional.empty(), new ZoneGroupStateParser(SpeakerEndpointPolicy.production()),
            new TransportStates());
    }

    @AfterEach
    void stop() {
        client.close();
        speaker.close();
    }

    private Instant later() {
        return clock.instant().plus(TestPatience.NETWORK);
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
        assertThat(report.enqueuedMetadata()).startsWith("<DIDL-Lite");

        speaker.answer("GetMediaInfo", SoapAnswers.response("GetMediaInfo", "AVTransport",
            "<CurrentURI>x-rincon-stream:RINCON_00000000000201400</CurrentURI>"
            + "<CurrentURIMetaData> </CurrentURIMetaData>"));
        PlayerReport noMetadata = value(calls.mediaInfo(PLAYER, later()));
        assertThat(noMetadata.source()).isEqualTo(SourceKind.LINEIN);
        assertThat(noMetadata.enqueuedMetadata()).isNull();
        speaker.answer("GetMediaInfo", SoapAnswers.response("GetMediaInfo", "AVTransport",
            "<CurrentURI>x-rincon-stream:RINCON_00000000000201400</CurrentURI>"));
        assertThat(value(calls.mediaInfo(PLAYER, later())).enqueuedMetadata()).isNull();
    }

    @Test
    void positionInfoGivesTheTrackUriAndTrackWhenTheMetadataIsDidl() {
        speaker.answer("GetPositionInfo", Fixtures.text("soap/position-info.xml"));

        PlayerReport report = value(calls.positionInfo(PLAYER, later()));

        assertThat(report.currentTrackUri()).startsWith("x-sonos-" + "http:");
        assertThat(report.track().title()).isEqualTo("Track 1");

        speaker.answer("GetPositionInfo", SoapAnswers.response("GetPositionInfo", "AVTransport",
            "<TrackURI>x-rincon-stream:RINCON_00000000000201400</TrackURI>"
            + "<TrackMetaData>NOT_IMPLEMENTED</TrackMetaData>"));
        assertThat(value(calls.positionInfo(PLAYER, later())).track()).isNull();
        speaker.answer("GetPositionInfo", SoapAnswers.response("GetPositionInfo", "AVTransport",
            "<TrackURI>x-rincon-stream:RINCON_00000000000201400</TrackURI>"));
        assertThat(value(calls.positionInfo(PLAYER, later())).track()).isNull();
    }

    @Test
    void favouritesAreReadInPagesUntilTheTotalIsReached() throws Exception {
        speaker.once("Browse", new Answer(200, SoapAnswers.browse("browse/favourites-page1.xml", 2, 3)));
        speaker.once("Browse", new Answer(200, SoapAnswers.browse("browse/favourites-page2.xml", 1, 3)));

        List<Favourite> favourites = value(calls.favourites(PLAYER, later()));

        assertThat(favourites).extracting(Favourite::title).containsExactly("Favourite 1", "Favourite 2",
            "Favourite 3");
        assertThat(speaker.awaitRequest().body()).contains("<StartingIndex>0</StartingIndex>")
            .contains("<RequestedCount>100</RequestedCount>").contains("<ObjectID>FV:2</ObjectID>")
            .contains("<BrowseFlag>BrowseDirectChildren</BrowseFlag>");
        assertThat(speaker.awaitRequest().body()).contains("<StartingIndex>2</StartingIndex>");
        assertThat(speaker.requests()).hasSize(2);
    }

    @Test
    void favouritesStopAtFiveHundredAndAtAnEmptyPage() {
        speaker.always("Browse", new Answer(200, SoapAnswers.browseOf(didlOf(100), 100, 1000)));

        assertThat(value(calls.favourites(PLAYER, later()))).hasSize(500);
        assertThat(speaker.requests()).hasSize(5);

        speaker.always("Browse", new Answer(200, SoapAnswers.browseOf(didlOf(0), 0, 1000)));
        assertThat(value(calls.favourites(PLAYER, later()))).isEmpty();
        assertThat(speaker.requests()).hasSize(6);
    }

    @Test
    void aFailedPageGivesTheFailureAsItWas() {
        speaker.once("Browse", new Answer(200, SoapAnswers.browse("browse/favourites-page1.xml", 2, 3)));
        speaker.once("Browse", new Answer(500, Fixtures.text("soap/fault-501.xml")));

        assertThat(calls.favourites(PLAYER, later()))
            .isEqualTo(new CallResult.Refused<List<Favourite>>(Refusal.OTHER, 501, Step.BROWSE));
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

    @Test
    void theLogsNeverCarryUrisMetadataAddressesOrPlayerIds() {
        speaker.answer("Browse", SoapAnswers.browse("browse/favourites-page1.xml", 2, 2));
        speaker.answer("GetZoneGroupState", Fixtures.text("soap/zone-group-state.xml"));
        speaker.answer("GetMediaInfo", Fixtures.text("soap/media-info.xml"));
        speaker.fail("Play", 500, Fixtures.text("soap/fault-714.xml"));
        speaker.answer(FakeSpeaker.get("/xml/device_description.xml"), Fixtures.text("device-description.xml"));
        List<String> logged;
        try (LogCapture log = new LogCapture()) {
            calls.favourites(PLAYER, later());
            calls.readTopology(PLAYER, later());
            calls.mediaInfo(PLAYER, later());
            calls.play(PLAYER, later());
            calls.deviceDescription(speaker.address(), later());
            calls.play(FakeIds.player(2), later());
            logged = new ArrayList<>(log.everything());
        }

        String all = String.join("\n", logged);
        assertThat(logged).anyMatch(line -> line.contains("action=Play") && line.contains(PLAYER.hashed()));
        assertThat(all).doesNotContain("RINCON").doesNotContain("x-sonos").doesNotContain("x-rincon")
            .doesNotContain("127.0.0.1").doesNotContain("DIDL").doesNotContain("192.0.2")
            .doesNotContain(String.valueOf(speaker.address().getPort())).doesNotContain("Lounge")
            .doesNotContain("Favourite");
    }

    private static String title(int number) {
        String tag = "dc:title";
        return "<" + tag + ">" + "Favourite " + number + "</" + tag + ">";
    }

    private static String didlOf(int count) {
        StringBuilder didl = new StringBuilder("<DIDL-Lite xmlns:dc=\"http://purl.org/dc/elements/1.1/\" "
            + "xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\">");
        for (int i = 1; i <= count; i++) {
            didl.append("<item id=\"FV:2/").append(i).append("\">").append(title(i)).append("</item>");
        }
        return didl.append("</DIDL-Lite>").toString();
    }
}
