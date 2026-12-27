package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.media.MusicItem;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.BadReason;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Deadlines;
import org.gregochr.home.sonos.device.ItemTarget;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.SpeakerItem;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.testing.CallsHarness;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The calls that play a music service's item (docs/STEP-12.md section 3). */
class ItemPlaysTest {

    private static final PlayerId PLAYER = CallsHarness.PLAYER;
    private static final String PLAYLIST = "pl.00000000000000000000000000000000";
    private static final String DESCRIPTOR = "SA_RINCON52231_X_#Svc52231-0-Token";

    private CallsHarness harness;
    private FakeSpeaker speaker;
    private SonosCalls calls;

    @BeforeEach
    void start() {
        harness = new CallsHarness();
        speaker = harness.speaker();
        calls = harness.calls();
        speaker.answer("SetAVTransportURI", Fixtures.text("soap/set-av-transport-uri-response.xml"));
        speaker.answer("Seek", Fixtures.text("soap/seek-response.xml"));
        speaker.answer("Play", Fixtures.text("soap/play-response.xml"));
        speaker.answer("RemoveTrackRangeFromQueue",
            SoapAnswers.response("RemoveTrackRangeFromQueue", "AVTransport", ""));
        addAnswers(7, 3);
    }

    @AfterEach
    void stop() {
        harness.close();
    }

    private void addAnswers(int first, int added) {
        speaker.answer("AddURIToQueue", SoapAnswers.response("AddURIToQueue", "AVTransport",
            "<FirstTrackNumberEnqueued>" + first + "</FirstTrackNumberEnqueued><NumTracksAdded>" + added
                + "</NumTracksAdded><NewQueueLength>" + (first + added - 1) + "</NewQueueLength>"));
    }

    private static ItemTarget item(MusicItem.Type type, String id, String title) {
        return new ItemTarget(new MusicItem(MusicItem.Provider.APPLE_MUSIC, type, id), title);
    }

    private static ItemTarget playlist() {
        return item(MusicItem.Type.PLAYLIST, PLAYLIST, "Dinner");
    }

    private CallResult<Void> play(ItemTarget target) {
        Deadlines later = Deadlines.fixed(harness.later());
        return calls.playItem(PLAYER, target, later, later);
    }

    private List<String> actions() {
        return speaker.requests().stream().map(request -> {
            String header = request.soapAction();
            return header.substring(header.lastIndexOf('#') + 1, header.lastIndexOf('"'));
        }).toList();
    }

    private static String unescaped(String xml) {
        return xml.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&");
    }

    private String argument(int request, String name) {
        String body = speaker.requests().get(request).body();
        return body.substring(body.indexOf("<" + name + ">") + name.length() + 2, body.indexOf("</" + name + ">"));
    }

    static Stream<Arguments> types() {
        return Stream.of(
            Arguments.of(MusicItem.Type.ALBUM, "1234567890", "x-rincon-cpcontainer:1004206calbum%3a1234567890",
                "00040000album%3a1234567890", "object.container.album.musicAlbum"),
            Arguments.of(MusicItem.Type.PLAYLIST, PLAYLIST, "x-rincon-cpcontainer:1006206cplaylist%3a" + PLAYLIST,
                "1006206cplaylist%3a" + PLAYLIST, "object.container.playlistContainer"),
            Arguments.of(MusicItem.Type.TRACK, "1234567890", "song%3a1234567890", "10032020song%3a1234567890",
                "object.item.audioItem.musicTrack"));
    }

    @ParameterizedTest
    @MethodSource("types")
    void eachTypeIsAddedAtTheEndOfTheQueueWithItsAddressAndItsDidl(MusicItem.Type type, String id, String uri,
                                                                   String didlId, String upnpClass) {
        assertThat(play(item(type, id, "Album 1 & <>"))).isEqualTo(new CallResult.Ok<Void>(null));

        assertThat(argument(0, "EnqueuedURI")).isEqualTo(uri);
        assertThat(argument(0, "DesiredFirstTrackNumberEnqueued")).isEqualTo("0");
        assertThat(argument(0, "EnqueueAsNext")).isEqualTo("0");
        String didl = unescaped(argument(0, "EnqueuedURIMetaData"));
        assertThat(didl).contains("<item id=\"" + didlId + "\" parentID=\"-1\" restricted=\"true\">")
            .contains("<dc:title>Album 1 &amp; &lt;&gt;</dc:title>")
            .contains("<upnp:class>" + upnpClass + "</upnp:class>").contains(DESCRIPTOR)
            .doesNotContain("<res").doesNotContain("<container");
    }

    @Test
    void theQueueIsLoadedSoughtAndPlayedAndOnlyThenAreTheEarlierTracksRemoved() {
        assertThat(play(playlist())).isEqualTo(new CallResult.Ok<Void>(null));

        assertThat(actions()).containsExactly("AddURIToQueue", "SetAVTransportURI", "Seek", "Play",
            "RemoveTrackRangeFromQueue");
        assertThat(argument(1, "CurrentURI")).isEqualTo("x-rincon-queue:" + PLAYER.uuid() + "#0");
        assertThat(argument(2, "Unit")).isEqualTo("TRACK_NR");
        assertThat(argument(2, "Target")).isEqualTo("7");
        assertThat(argument(4, "UpdateID")).isEqualTo("0");
        assertThat(argument(4, "StartingIndex")).isEqualTo("1");
        assertThat(argument(4, "NumberOfTracks")).isEqualTo("6");
    }

    @Test
    void withNothingBeforeTheFirstAddedTrackNothingIsRemoved() {
        addAnswers(1, 3);

        assertThat(play(playlist())).isEqualTo(new CallResult.Ok<Void>(null));

        assertThat(actions()).containsExactly("AddURIToQueue", "SetAVTransportURI", "Seek", "Play");
        assertThat(argument(2, "Target")).isEqualTo("1");
    }

    @Test
    void oneEarlierTrackIsRemoved() {
        addAnswers(2, 1);

        play(playlist());

        assertThat(argument(4, "NumberOfTracks")).isEqualTo("1");
    }

    @Test
    void eachCallAsksForItsOwnDeadlineAndTheAddForItsOwn() {
        List<String> asked = new ArrayList<>();
        Deadlines add = () -> {
            asked.add("add after " + actions().size());
            return harness.later();
        };
        Deadlines other = () -> {
            asked.add("call after " + actions().size());
            return harness.later();
        };

        calls.playItem(PLAYER, playlist(), add, other);

        assertThat(asked).containsExactly("add after 0", "call after 1", "call after 2", "call after 3",
            "call after 4");
    }

    static Stream<Arguments> refusals() {
        return Stream.of(
            Arguments.of("AddURIToQueue", Step.ADD_TO_QUEUE, List.of("AddURIToQueue")),
            Arguments.of("SetAVTransportURI", Step.SET_URI, List.of("AddURIToQueue", "SetAVTransportURI")),
            Arguments.of("Seek", Step.SEEK, List.of("AddURIToQueue", "SetAVTransportURI", "Seek")),
            Arguments.of("Play", Step.PLAY, List.of("AddURIToQueue", "SetAVTransportURI", "Seek", "Play")));
    }

    @ParameterizedTest
    @MethodSource("refusals")
    void aRefusalAtAStepNamesItAndStopsThereWithNothingRemoved(String action, Step step, List<String> sent) {
        speaker.fail(action, 500, Fixtures.text("soap/fault-800.xml"));

        assertThat(play(playlist())).isEqualTo(new CallResult.Refused<Void>(Refusal.NOT_COORDINATOR_OR_UNPLAYABLE,
            800, step));

        assertThat(actions()).isEqualTo(sent);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "<FirstTrackNumberEnqueued>7</FirstTrackNumberEnqueued><NumTracksAdded>0</NumTracksAdded>",
        "<FirstTrackNumberEnqueued>7</FirstTrackNumberEnqueued>",
        "<FirstTrackNumberEnqueued>0</FirstTrackNumberEnqueued><NumTracksAdded>3</NumTracksAdded>",
        "<NumTracksAdded>3</NumTracksAdded>"})
    void anAnswerThatSaysNothingWasAddedIsAFailureAndTheQueueIsLeftAlone(String arguments) {
        speaker.answer("AddURIToQueue", SoapAnswers.response("AddURIToQueue", "AVTransport", arguments));

        assertThat(play(playlist())).isEqualTo(new CallResult.BadAnswer<Void>(Step.ADD_TO_QUEUE,
            BadReason.UNPARSEABLE));

        assertThat(actions()).containsExactly("AddURIToQueue");
    }

    @Test
    void anAddWhoseConnectionIsResetIsNotRepeated() {
        speaker.always("AddURIToQueue", new FakeSpeaker.Reset());

        assertThat(play(playlist())).isInstanceOf(CallResult.Failure.class);

        assertThat(actions()).containsExactly("AddURIToQueue");
    }

    @Test
    void aClearingThatWorksLogsNothing() {
        try (LogCapture log = new LogCapture(ItemPlays.class)) {
            assertThat(play(playlist())).isEqualTo(new CallResult.Ok<Void>(null));

            assertThat(actions()).endsWith("RemoveTrackRangeFromQueue");
            assertThat(log.messages()).isEmpty();
        }
    }

    @Test
    void aClearingThatIsRefusedIsLoggedAndThePlayStillSucceeds() {
        speaker.fail("RemoveTrackRangeFromQueue", 500, Fixtures.text("soap/fault-800.xml"));

        try (LogCapture log = new LogCapture(ItemPlays.class)) {
            assertThat(play(playlist())).isEqualTo(new CallResult.Ok<Void>(null));

            assertThat(log.messages()).singleElement().asString().contains("not cleared").contains("refused")
                .doesNotContain(PLAYLIST).doesNotContain("Dinner");
        }
    }

    /**
     * The calls are stubbed: a real exchange times out only on real time, and a deadline short enough for a test can
     * end before a loaded speaker has seen the request.
     */
    @Test
    void aClearingThatTimesOutIsLoggedAndThePlayStillSucceeds() {
        SonosCalls stubbed = mock(SonosCalls.class);
        ItemQueueCalls stubbedQueue = mock(ItemQueueCalls.class);
        ItemTarget target = playlist();
        SpeakerItem entry = SpeakerItem.of(target.item());
        Deadline deadline = harness.later();
        Deadlines deadlines = Deadlines.fixed(deadline);
        String queue = "x-rincon-queue:" + PLAYER.uuid() + "#0";
        when(stubbedQueue.add(PLAYER, entry.uri(), DidlWriter.item(entry, target.title()), deadline))
            .thenReturn(new CallResult.Ok<>(new AddedTracks(7, 3)));
        when(stubbed.setUri(PLAYER, queue, "", deadline)).thenReturn(new CallResult.Ok<>(null));
        when(stubbed.seek(PLAYER, 7, deadline)).thenReturn(new CallResult.Ok<>(null));
        when(stubbed.play(PLAYER, deadline)).thenReturn(new CallResult.Ok<>(null));
        when(stubbedQueue.removeTracks(PLAYER, 1, 6, deadline))
            .thenReturn(new CallResult.TimedOut<>(Step.REMOVE_TRACKS, false));

        try (LogCapture log = new LogCapture(ItemPlays.class)) {
            assertThat(new ItemPlays(stubbed, stubbedQueue, bound -> 0).play(PLAYER, target, deadlines, deadlines))
                .isEqualTo(new CallResult.Ok<Void>(null));

            assertThat(log.messages()).singleElement().asString().contains("not cleared").contains("timed-out");
        }
        verify(stubbedQueue).removeTracks(PLAYER, 1, 6, deadline);
    }

    @Test
    void aClearingIsSkippedWhenTheCommandHasRunOutOfTime() {
        Deadline passed = Deadline.after(Ticker.system(), Duration.ZERO);
        Deadlines other = () -> actions().contains("Play") ? passed : harness.later();

        try (LogCapture log = new LogCapture(ItemPlays.class)) {
            assertThat(calls.playItem(PLAYER, playlist(), Deadlines.fixed(harness.later()), other))
                .isEqualTo(new CallResult.Ok<Void>(null));

            assertThat(actions()).containsExactly("AddURIToQueue", "SetAVTransportURI", "Seek", "Play");
            assertThat(log.messages()).singleElement().asString().contains("ran out of time");
        }
    }
}
