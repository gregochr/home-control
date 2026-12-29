package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Deadlines;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteIds;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.GlobalPlayer;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Playing;
import org.gregochr.home.sonos.device.RelaySource;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.CallsHarness;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.gregochr.home.sonos.testing.FakeSpeaker.Held;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The calls the radio relay makes: playing and loading a relay address, and the one direct read it learns from. */
class SonosRelayCallsTest {

    private static final PlayerId PLAYER = CallsHarness.PLAYER;
    private static final String OWN = "x-sonosapi-stream:s0000?sid=254&flags=8224&sn=1";
    private static final String RELAY = "x-rincon-mp3radio://192.0.2.20:8791/radio/0123456789abcdef";

    private CallsHarness harness;
    private FakeSpeaker speaker;
    private SonosCalls calls;

    @BeforeEach
    void start() {
        harness = new CallsHarness();
        speaker = harness.speaker();
        calls = harness.calls();
        speaker.always("Browse", new Answer(200, SoapAnswers.browse("browse/favourites-all.xml", 19, 19)));
        speaker.answer("SetAVTransportURI", Fixtures.text("soap/set-av-transport-uri-response.xml"));
        speaker.answer("AddURIToQueue", Fixtures.text("soap/add-uri-to-queue-response.xml"));
        speaker.answer("Seek", Fixtures.text("soap/seek-response.xml"));
        speaker.answer("Play", Fixtures.text("soap/play-response.xml"));
    }

    @AfterEach
    void stop() {
        harness.close();
    }

    private Deadlines deadlines() {
        return Deadlines.fixed(harness.later());
    }

    private static String favouriteId(int number) {
        return FavouriteIds.of("FV:2/" + number);
    }

    private List<String> actions() {
        return speaker.requests().stream().map(request -> request.soapAction()
            .substring(request.soapAction().lastIndexOf('#') + 1, request.soapAction().lastIndexOf('"'))).toList();
    }

    private static String unescaped(String xml) {
        return xml.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&");
    }

    private static Favourite radio(String uri, String art) {
        return new Favourite("FV:2/1", "Radio & <One>", FavouriteType.INSTANT_PLAY, uri, "<DIDL/>",
            "object.item.audioItem.audioBroadcast", null, art);
    }

    @ParameterizedTest
    @ValueSource(strings = {"SetAVTransportURI", "Play"})
    void aPlayThatFaultsThroughTheRelayIsPlayedDirectlyInTheSameCommand(String action) throws Exception {
        speaker.once(action, new Answer(500, Fixtures.text("soap/fault-701.xml")));

        CallResult<FavouritePlay> result = calls.playFavourite(PLAYER, favouriteId(1),
            new RelaySource(OWN, RELAY), deadlines());

        FavouritePlay played = ((CallResult.Ok<FavouritePlay>) result).value();
        assertThat(played.kind()).isEqualTo(FavouritePlay.Kind.PLAYED);
        assertThat(played.relayed()).isFalse();
        assertThat(played.missedRelay()).isTrue();
        assertThat(actions()).endsWith("SetAVTransportURI", "Play");
        assertThat(speaker.requests().get(speaker.requests().size() - 2).body()).contains("x-sonosapi-stream")
            .doesNotContain("x-rincon-mp3radio");
    }

    @Test
    void clearingSendsAnEmptyAddressAndNoPlay() {
        assertThat(calls.clear(PLAYER, harness.later())).isInstanceOf(CallResult.Ok.class);

        assertThat(actions()).containsExactly("SetAVTransportURI");
        assertThat(speaker.requests().get(0).body()).contains("<CurrentURI></CurrentURI>");
    }

    @Test
    void aFavouriteStillOfTheLearnedUriIsGivenTheRelayAddressWithItsTitle() throws Exception {
        CallResult<FavouritePlay> result = calls.playFavourite(PLAYER, favouriteId(1),
            new RelaySource(OWN, RELAY), deadlines());

        FavouritePlay played = ((CallResult.Ok<FavouritePlay>) result).value();
        assertThat(played.kind()).isEqualTo(FavouritePlay.Kind.PLAYED);
        assertThat(played.uri()).isEqualTo(OWN);
        assertThat(played.relayed()).isTrue();
        assertThat(played.relayedFrom().uri()).isEqualTo(OWN);
        assertThat(played.missedRelay()).isFalse();
        assertThat(actions()).containsExactly("Browse", "SetAVTransportURI", "Play");
        String body = speaker.requests().get(1).body();
        assertThat(body).contains("<CurrentURI>" + RELAY + "</CurrentURI>");
        assertThat(unescaped(body)).contains("Favourite 1").contains(RELAY).doesNotContain("x-sonosapi-stream");
    }

    @Test
    void aFavouriteWhoseUriHasChangedOrIsQueuedIsPlayedAsBefore() throws Exception {
        calls.playFavourite(PLAYER, favouriteId(1), new RelaySource("x-sonosapi-stream:other", RELAY), deadlines());
        calls.playFavourite(PLAYER, favouriteId(9), new RelaySource(OWN, RELAY), deadlines());

        assertThat(speaker.requests()).noneMatch(request -> request.body().contains(RELAY));
    }

    @Test
    void aLoadSetsTheRelayAddressWithTitleAndArtAndPlaysOnlyWhenAsked() throws Exception {
        assertThat(calls.load(PLAYER, radio(OWN, "http://h.example.com/a.png"), RELAY, true, deadlines()))
            .isEqualTo(new CallResult.Ok<Void>(null));

        assertThat(actions()).containsExactly("SetAVTransportURI", "Play");
        String metadata = unescaped(unescaped(speaker.requests().get(0).body()));
        assertThat(metadata).contains("Radio & <One>").contains("albumArtURI>http://h.example.com/a.png<")
            .contains("object.item.audioItem.audioBroadcast");
    }

    @Test
    void aLoadOfTheFavouritesOwnUriCarriesItsOwnMetadataAndCanLeaveTheRoomStopped() throws Exception {
        calls.load(PLAYER, radio(OWN, null), null, false, deadlines());

        assertThat(actions()).containsExactly("SetAVTransportURI");
        assertThat(speaker.requests().get(0).body()).contains("<CurrentURI>" + OWN.replace("&", "&amp;"))
            .contains("<CurrentURIMetaData>&lt;DIDL/&gt;</CurrentURIMetaData>");
    }

    @Test
    void aFavouriteWithNoArtHasNoArtInItsRelayMetadata() throws Exception {
        calls.load(PLAYER, radio(OWN, null), RELAY, false, deadlines());

        assertThat(unescaped(speaker.requests().get(0).body())).doesNotContain("albumArtURI");
    }

    @Test
    void onlyAFavouritePlayedDirectlyIsLoaded() {
        Favourite queued = radio("x-rincon-cpcontainer:abc", null);

        assertThatThrownBy(() -> calls.load(PLAYER, queued, RELAY, true, deadlines()))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(speaker.requests()).isEmpty();
    }

    @Test
    void aFailedLoadDoesNotPlay() throws Exception {
        speaker.fail("SetAVTransportURI", 500, Fixtures.text("soap/fault-701.xml"));

        assertThat(calls.load(PLAYER, radio(OWN, null), RELAY, true, deadlines()))
            .isInstanceOf(CallResult.Failure.class);
        assertThat(actions()).containsExactly("SetAVTransportURI");
    }

    @Test
    void theDirectReadGivesTheStateTheMediaAndTheTrackAddress() {
        speaker.answer("GetTransportInfo", Fixtures.text("soap/transport-info.xml"));
        speaker.always("GetMediaInfo", new Answer(200, Fixtures.text("soap/media-info.xml")));
        speaker.answer("GetPositionInfo", Fixtures.text("soap/position-info.xml"));

        CallResult<Playing> read = calls.playing(PLAYER, deadlines());

        assertThat(read).isInstanceOfSatisfying(CallResult.Ok.class, ok -> {
            Playing playing = (Playing) ok.value();
            assertThat(playing.transport()).isEqualTo(TransportState.PLAYING);
            assertThat(playing.mediaUri()).isNotNull();
            assertThat(playing.trackUri()).isNotNull();
        });
        assertThat(actions()).containsExactly("GetMediaInfo", "GetPositionInfo", "GetMediaInfo",
            "GetTransportInfo");
    }

    @Test
    void aPauseMadeWhileTheAddressesAreReadIsSeen() throws Exception {
        speaker.answer("GetTransportInfo", Fixtures.text("soap/transport-info.xml"));
        speaker.always("GetMediaInfo", new Answer(200, Fixtures.text("soap/media-info.xml")));
        CountDownLatch gate = speaker.gate();
        speaker.always("GetPositionInfo",
            new Held(gate, new Answer(200, Fixtures.text("soap/position-info.xml"))));

        CompletableFuture<CallResult<Playing>> read =
            CompletableFuture.supplyAsync(() -> calls.playing(PLAYER, deadlines()));
        while (!speaker.awaitRequest().soapAction().contains("GetPositionInfo")) {
            // Every request before it has been answered.
        }
        speaker.answer("GetTransportInfo",
            Fixtures.text("soap/transport-info.xml").replace(">PLAYING<", ">PAUSED_PLAYBACK<"));
        gate.countDown();

        assertThat(read.get(30, TimeUnit.SECONDS)).isInstanceOfSatisfying(CallResult.Ok.class,
            ok -> assertThat(((Playing) ok.value()).transport()).isEqualTo(TransportState.PAUSED));
    }

    @Test
    void aReadDuringWhichTheMediaChangedPairsNoAddresses() {
        speaker.answer("GetTransportInfo", Fixtures.text("soap/transport-info.xml"));
        speaker.once("GetMediaInfo", new Answer(200, Fixtures.text("soap/media-info.xml")));
        speaker.answer("GetMediaInfo", SoapAnswers.response("GetMediaInfo", "AVTransport",
            "<CurrentURI>x-sonosapi-stream:another</CurrentURI>"));
        speaker.answer("GetPositionInfo", Fixtures.text("soap/position-info.xml"));

        CallResult<Playing> read = calls.playing(PLAYER, deadlines());

        assertThat(read).isInstanceOfSatisfying(CallResult.Ok.class, ok -> {
            Playing playing = (Playing) ok.value();
            assertThat(playing.mediaUri()).isNull();
            assertThat(playing.trackUri()).isNull();
        });
    }

    @Test
    void aStationGoesThroughTheRelayOrAsItIsAndWithNoPictureNamesNone() {
        Favourite station = GlobalPlayer.station("global_svc_901", "Calm", null);

        CallResult<FavouritePlay> direct = calls.playStation(PLAYER, station, null, deadlines());
        CallResult<FavouritePlay> relayed = calls.playStation(PLAYER, station,
            new RelaySource(station.uri(), RELAY), deadlines());

        assertThat(((CallResult.Ok<FavouritePlay>) direct).value().uri()).isEqualTo(station.uri());
        assertThat(((CallResult.Ok<FavouritePlay>) relayed).value().relayed()).isTrue();
        assertThat(actions()).containsExactly("SetAVTransportURI", "Play", "SetAVTransportURI", "Play");
        assertThat(speaker.requests()).noneMatch(request -> request.body().contains("albumArtURI"));
    }

    /** The service notes the address before it is sent, so it has to be told first. */
    @Test
    void theAddressItselfSentAfterOrInPlaceOfTheRelaysIsToldFirst() {
        List<String> told = new ArrayList<>();
        RelaySource source = new RelaySource(OWN, RELAY).telling(failure -> told.add(
            (failure == null ? "never sent" : failure.step().label()) + " after " + speaker.requests().size()));
        speaker.once("Play", new Answer(500, Fixtures.text("soap/fault-701.xml")));

        calls.playFavourite(PLAYER, favouriteId(1), source, deadlines());
        calls.playFavourite(PLAYER, favouriteId(1),
            new RelaySource("x-sonosapi-stream:other", RELAY).telling(source.missed()), deadlines());

        assertThat(told).containsExactly("play after 3", "never sent after 6");
    }
}
