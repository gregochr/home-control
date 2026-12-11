package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Deadlines;
import org.gregochr.home.sonos.device.FavouriteIds;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.StreamTarget;
import org.gregochr.home.sonos.testing.CallsHarness;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** The calls that write: joining, leaving, loading a URI, queueing, seeking, and playing a favourite or a stream. */
class SonosWriteCallsTest {

    private static final PlayerId PLAYER = CallsHarness.PLAYER;
    private static final PlayerId OTHER = FakeIds.player(2);
    private static final String ENVELOPE = "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" "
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

    private Deadlines deadlines() {
        return Deadlines.fixed(later());
    }

    private static String arguments(String action, String inner) {
        return ENVELOPE + "<u:" + action + " xmlns:u=\"urn:schemas-upnp-org:service:AVTransport:1\">" + inner
            + "</u:" + action + "></s:Body></s:Envelope>";
    }

    private static String queueUri() {
        return "x-rincon-queue:" + PLAYER.uuid() + "#0";
    }

    private List<String> actions() {
        return speaker.requests().stream().map(request -> action(request.soapAction())).toList();
    }

    /** The action name in a SOAPACTION header such as {@code "urn:...:1#Play"}. */
    private static String action(String header) {
        return header.substring(header.lastIndexOf('#') + 1, header.lastIndexOf('"'));
    }

    private void browseAll() {
        speaker.always("Browse", new Answer(200, SoapAnswers.browse("browse/favourites-all.xml", 19, 19)));
    }

    private void answersToEveryWrite() {
        speaker.answer("SetAVTransportURI", Fixtures.text("soap/set-av-transport-uri-response.xml"));
        speaker.answer("AddURIToQueue", Fixtures.text("soap/add-uri-to-queue-response.xml"));
        speaker.answer("Seek", Fixtures.text("soap/seek-response.xml"));
        speaker.answer("Play", Fixtures.text("soap/play-response.xml"));
        speaker.answer("BecomeCoordinatorOfStandaloneGroup", Fixtures.text("soap/become-standalone-response.xml"));
    }

    private static String unescaped(String xml) {
        return xml.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&");
    }

    private static String favouriteId(int number) {
        return FavouriteIds.of("FV:2/" + number);
    }

    @Test
    void aJoinLoadsTheCoordinatorsRinconUriWithEmptyMetadata() throws Exception {
        answersToEveryWrite();

        assertThat(calls.join(PLAYER, OTHER, later())).isEqualTo(new CallResult.Ok<Void>(null));

        FakeSpeaker.Recorded request = speaker.awaitRequest();
        assertThat(request.path()).isEqualTo("/MediaRenderer/AVTransport/Control");
        assertThat(request.body()).isEqualTo(arguments("SetAVTransportURI", "<InstanceID>0</InstanceID>"
            + "<CurrentURI>x-rincon:" + OTHER.uuid() + "</CurrentURI><CurrentURIMetaData></CurrentURIMetaData>"));
    }

    @Test
    void aLeaveBecomesCoordinatorOfAStandaloneGroup() throws Exception {
        answersToEveryWrite();

        assertThat(calls.leave(PLAYER, later())).isEqualTo(new CallResult.Ok<Void>(null));

        assertThat(speaker.awaitRequest().body()).isEqualTo(arguments("BecomeCoordinatorOfStandaloneGroup",
            "<InstanceID>0</InstanceID>"));
    }

    @Test
    void aRefusedJoinOrLeaveNamesItsOwnStep() {
        speaker.fail("SetAVTransportURI", 500, Fixtures.text("soap/fault-701.xml"));
        speaker.fail("BecomeCoordinatorOfStandaloneGroup", 500, Fixtures.text("soap/fault-701.xml"));

        assertThat(calls.join(PLAYER, OTHER, later()))
            .isEqualTo(new CallResult.Refused<Void>(Refusal.NOT_AVAILABLE_NOW, 701, Step.JOIN));
        assertThat(calls.leave(PLAYER, later()))
            .isEqualTo(new CallResult.Refused<Void>(Refusal.NOT_AVAILABLE_NOW, 701, Step.LEAVE));
    }

    @Test
    void aStreamIsLoadedWithItsDidlAndThenPlayed() throws Exception {
        answersToEveryWrite();
        StreamTarget target = new StreamTarget("x-rincon-mp3radio://h.example.com/a?x=1&y=2", "Favourite 7 & <>");

        assertThat(calls.playStream(PLAYER, target, deadlines())).isEqualTo(new CallResult.Ok<Void>(null));

        assertThat(actions()).containsExactly("SetAVTransportURI", "Play");
        String body = speaker.requests().get(0).body();
        assertThat(body).contains("<CurrentURI>x-rincon-mp3radio://h.example.com/a?x=1&amp;y=2</CurrentURI>");
        String didl = unescaped(body.substring(body.indexOf("<CurrentURIMetaData>") + "<CurrentURIMetaData>".length(),
            body.indexOf("</CurrentURIMetaData>")));
        assertThat(didl).startsWith("<DIDL-Lite").contains("<dc:title>Favourite 7 &amp; &lt;&gt;</dc:title>")
            .contains("<upnp:class>object.item.audioItem.audioBroadcast</upnp:class>");
    }

    @Test
    void aStreamThatCannotBeLoadedIsNotPlayed() {
        speaker.fail("SetAVTransportURI", 500, Fixtures.text("soap/fault-714.xml"));

        StreamTarget target = new StreamTarget("https://h.example.com/a", "T");

        CallResult<Void> result = calls.playStream(PLAYER, target, deadlines());

        assertThat(result).isEqualTo(new CallResult.Refused<Void>(Refusal.UNPLAYABLE, 714, Step.SET_URI));
        assertThat(actions()).containsExactly("SetAVTransportURI");
    }

    @Test
    void aDirectFavouriteLoadsItsUriAndMetadataVerbatimThenPlays() throws Exception {
        answersToEveryWrite();
        browseAll();

        CallResult<FavouritePlay> result = calls.playFavourite(PLAYER, favouriteId(1), deadlines());

        assertThat(result).isEqualTo(new CallResult.Ok<>(FavouritePlay.played(
            "x-sonosapi-stream:s0000?sid=254&flags=8224&sn=1")));
        assertThat(actions()).containsExactly("Browse", "SetAVTransportURI", "Play");
        String body = speaker.requests().get(1).body();
        assertThat(body).contains("<CurrentURI>x-sonosapi-stream:s0000?sid=254&amp;flags=8224&amp;sn=1</CurrentURI>");
        String metadata = unescaped(body.substring(body.indexOf("<CurrentURIMetaData>")
            + "<CurrentURIMetaData>".length(), body.indexOf("</CurrentURIMetaData>")));
        assertThat(metadata).startsWith("<DIDL-Lite").contains("<dc:title>Favourite 1</dc:title>");
    }

    @Test
    void everyDeviceCallOfAQueuedFavouriteAsksForItsOwnDeadlineJustBeforeTheCall() throws Exception {
        answersToEveryWrite();
        browseAll();
        List<String> asked = new ArrayList<>();
        Deadlines counting = () -> {
            asked.add("asked after " + actions().size() + " requests");
            return later();
        };

        calls.playFavourite(PLAYER, favouriteId(9), counting);

        assertThat(actions()).containsExactly("Browse", "AddURIToQueue", "SetAVTransportURI", "Seek", "Play");
        assertThat(asked).containsExactly("asked after 0 requests", "asked after 1 requests",
            "asked after 2 requests", "asked after 3 requests", "asked after 4 requests");
    }

    @Test
    void everyDeviceCallOfADirectFavouriteAndOfAStreamAsksForItsOwnDeadline() throws Exception {
        answersToEveryWrite();
        browseAll();
        List<String> asked = new ArrayList<>();
        Deadlines counting = () -> {
            asked.add("call " + actions().size());
            return later();
        };

        calls.playFavourite(PLAYER, favouriteId(1), counting);
        calls.playStream(PLAYER, new StreamTarget("https://h.example.com/a", "T"), counting);

        assertThat(asked).containsExactly("call 0", "call 1", "call 2", "call 3", "call 4");
    }

    @Test
    void aFavouriteWithNoMetadataLoadsEmptyMetadata() throws Exception {
        answersToEveryWrite();
        String didl = "<DIDL-Lite xmlns:dc=\"http://purl.org/dc/elements/1.1/\" "
            + "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\" "
            + "xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\">"
            + "<item id=\"FV:2/50\" parentID=\"FV:2\" restricted=\"false\"><dc:title>Favourite 50</dc:title>"
            + "<res protocolInfo=\"x-rincon-mp3radio:*:*:*\">x-sonosapi-stream:s0001?sid=254&amp;flags=8224</res>"
            + "</item></DIDL-Lite>";
        speaker.always("Browse", new Answer(200, SoapAnswers.browseOf(didl, 1, 1)));

        CallResult<FavouritePlay> result = calls.playFavourite(PLAYER, favouriteId(50), deadlines());

        assertThat(result).isEqualTo(
            new CallResult.Ok<>(FavouritePlay.played("x-sonosapi-stream:s0001?sid=254&flags=8224")));
        assertThat(speaker.requests().get(1).body()).contains("<CurrentURIMetaData></CurrentURIMetaData>");
    }

    @Test
    void aQueuedFavouriteIsAppendedThenTheQueueIsLoadedSoughtAndPlayedWithNoOtherQueueCall() throws Exception {
        answersToEveryWrite();
        browseAll();

        CallResult<FavouritePlay> result = calls.playFavourite(PLAYER, favouriteId(9), deadlines());

        assertThat(actions()).containsExactly("Browse", "AddURIToQueue", "SetAVTransportURI", "Seek", "Play");
        String add = speaker.requests().get(1).body();
        String enqueued = add.substring(add.indexOf("<EnqueuedURI>") + "<EnqueuedURI>".length(),
            add.indexOf("</EnqueuedURI>")).replace("&amp;", "&");
        assertThat(enqueued).startsWith("x-rincon-cpcontainer:");
        // The play records the favourite's own address, not the queue it was loaded through.
        assertThat(result).isEqualTo(new CallResult.Ok<>(FavouritePlay.played(enqueued)));
        assertThat(add).contains("<EnqueuedURI>x-rincon-cpcontainer:").contains(
            "<DesiredFirstTrackNumberEnqueued>0</DesiredFirstTrackNumberEnqueued><EnqueueAsNext>1</EnqueueAsNext>");
        assertThat(speaker.requests().get(2).body()).contains("<CurrentURI>" + queueUri() + "</CurrentURI>"
            + "<CurrentURIMetaData></CurrentURIMetaData>");
        assertThat(speaker.requests().get(3).body()).contains("<Unit>TRACK_NR</Unit><Target>7</Target>");
    }

    @Test
    void aContainerWithNoUriIsQueuedFromTheItemIdOfItsMetadata() throws Exception {
        answersToEveryWrite();
        browseAll();

        calls.playFavourite(PLAYER, favouriteId(16), deadlines());

        assertThat(actions()).containsExactly("Browse", "AddURIToQueue", "SetAVTransportURI", "Seek", "Play");
        assertThat(speaker.requests().get(1).body())
            .contains("<EnqueuedURI>x-rincon-cpcontainer:0000000000000000</EnqueuedURI>");
    }

    @Test
    void aRenamedFavouriteIsStillFoundByItsId() throws Exception {
        answersToEveryWrite();
        String renamed = Fixtures.text("browse/favourites-all.xml").replace("<dc:title>Favourite 1</dc:title>",
            "<dc:title>Favourite 100</dc:title>");
        speaker.always("Browse", new Answer(200, SoapAnswers.browseOf(renamed, 19, 19)));

        CallResult<FavouritePlay> result = calls.playFavourite(PLAYER, favouriteId(1), deadlines());

        assertThat(result).isInstanceOf(CallResult.Ok.class);
        assertThat(actions()).containsExactly("Browse", "SetAVTransportURI", "Play");
    }

    @Test
    void aFavouriteThatIsNotListedIsGoneAndNothingIsSent() {
        browseAll();

        CallResult<FavouritePlay> result = calls.playFavourite(PLAYER, FavouriteIds.of("FV:2/99"), deadlines());

        assertThat(result).isEqualTo(new CallResult.Ok<>(new FavouritePlay(FavouritePlay.Kind.GONE, null)));
        assertThat(actions()).containsExactly("Browse");
    }

    static Stream<Arguments> noRoute() {
        return Stream.of(Arguments.of(15), Arguments.of(17), Arguments.of(18));
    }

    @ParameterizedTest
    @MethodSource("noRoute")
    void aFavouriteWithNoRouteSendsNothingButTheBrowse(int number) {
        browseAll();

        CallResult<FavouritePlay> result = calls.playFavourite(PLAYER, favouriteId(number), deadlines());

        assertThat(result).isEqualTo(new CallResult.Ok<>(new FavouritePlay(FavouritePlay.Kind.NO_PLAYABLE_URI,
            null)));
        assertThat(actions()).containsExactly("Browse");
        assertThat(speaker.requests()).noneMatch(request -> request.body().contains("<CurrentURI></CurrentURI>"));
    }

    @Test
    void aFailedBrowseIsTheFailureAndNothingIsLoaded() {
        speaker.fail("Browse", 500, Fixtures.text("soap/fault-501.xml"));

        CallResult<FavouritePlay> result = calls.playFavourite(PLAYER, favouriteId(1), deadlines());

        assertThat(result).isInstanceOf(CallResult.Failure.class);
        assertThat(((CallResult.Failure<FavouritePlay>) result).step()).isEqualTo(Step.BROWSE);
        assertThat(actions()).containsExactly("Browse");
    }

    @Test
    void aRefusalAtEachStepOfAQueuedPlayNamesThatStepAndStopsThere() {
        browseAll();
        speaker.answer("AddURIToQueue", Fixtures.text("soap/add-uri-to-queue-response.xml"));
        speaker.fail("SetAVTransportURI", 500, Fixtures.text("soap/fault-714.xml"));

        CallResult<FavouritePlay> loadFailed = calls.playFavourite(PLAYER, favouriteId(9), deadlines());

        assertThat(loadFailed).isEqualTo(new CallResult.Refused<FavouritePlay>(Refusal.UNPLAYABLE, 714,
            Step.SET_URI));
        assertThat(actions()).containsExactly("Browse", "AddURIToQueue", "SetAVTransportURI");
    }

    @Test
    void aRefusedAddToQueueAndARefusedSeekNameTheirSteps() {
        browseAll();
        speaker.fail("AddURIToQueue", 500, Fixtures.text("soap/fault-800.xml"));

        assertThat(calls.playFavourite(PLAYER, favouriteId(9), deadlines())).isEqualTo(new CallResult.Refused<
            FavouritePlay>(Refusal.NOT_COORDINATOR_OR_UNPLAYABLE, 800, Step.ADD_TO_QUEUE));

        speaker.answer("AddURIToQueue", Fixtures.text("soap/add-uri-to-queue-response.xml"));
        speaker.answer("SetAVTransportURI", Fixtures.text("soap/set-av-transport-uri-response.xml"));
        speaker.fail("Seek", 500, Fixtures.text("soap/fault-701.xml"));

        assertThat(calls.playFavourite(PLAYER, favouriteId(9), deadlines())).isEqualTo(new CallResult.Refused<
            FavouritePlay>(Refusal.NOT_AVAILABLE_NOW, 701, Step.SEEK));
    }

    @Test
    void aQueueAnswerWithoutAUsableTrackNumberIsABadAnswerAndTheQueueIsNotLoaded() {
        browseAll();
        String bad = SoapAnswers.response("AddURIToQueue", "AVTransport",
            "<FirstTrackNumberEnqueued>0</FirstTrackNumberEnqueued>");
        speaker.answer("AddURIToQueue", bad);

        CallResult<FavouritePlay> result = calls.playFavourite(PLAYER, favouriteId(9), deadlines());

        assertThat(result).isInstanceOf(CallResult.BadAnswer.class);
        assertThat(actions()).containsExactly("Browse", "AddURIToQueue");
    }

    @Test
    void aQueueAnswerThatIsNotANumberIsABadAnswer() {
        browseAll();
        speaker.answer("AddURIToQueue", SoapAnswers.response("AddURIToQueue", "AVTransport",
            "<FirstTrackNumberEnqueued>seven</FirstTrackNumberEnqueued>"));

        assertThat(calls.playFavourite(PLAYER, favouriteId(9), deadlines())).isInstanceOf(CallResult.BadAnswer.class);
    }

    @Test
    void aQueueAnswerWithNoTrackNumberAtAllIsABadAnswer() {
        browseAll();
        speaker.answer("AddURIToQueue", SoapAnswers.response("AddURIToQueue", "AVTransport", ""));

        assertThat(calls.playFavourite(PLAYER, favouriteId(9), deadlines())).isInstanceOf(CallResult.BadAnswer.class);
    }
}
