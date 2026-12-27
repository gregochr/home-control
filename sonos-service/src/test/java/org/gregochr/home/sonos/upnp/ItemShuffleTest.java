package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntUnaryOperator;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.media.MusicItem;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Deadlines;
import org.gregochr.home.sonos.device.ItemTarget;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Shuffle;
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
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** A play of an item with shuffle asked on, off or not at all (docs/STEP-12.md section 5). */
class ItemShuffleTest {

    private static final PlayerId PLAYER = CallsHarness.PLAYER;
    private static final String PLAYLIST = "pl.00000000000000000000000000000000";
    private static final int FIRST = 7;
    private static final String GET = "GetTransportSettings";
    private static final String SET = "SetPlayMode";

    private CallsHarness harness;
    private FakeSpeaker speaker;
    private final List<Integer> bounds = new ArrayList<>();

    @BeforeEach
    void start() {
        harness = new CallsHarness();
        speaker = harness.speaker();
        speaker.answer("SetAVTransportURI", Fixtures.text("soap/set-av-transport-uri-response.xml"));
        speaker.answer("Seek", Fixtures.text("soap/seek-response.xml"));
        speaker.answer("Play", Fixtures.text("soap/play-response.xml"));
        speaker.answer(SET, SoapAnswers.response(SET, "AVTransport", ""));
        speaker.answer("RemoveTrackRangeFromQueue",
            SoapAnswers.response("RemoveTrackRangeFromQueue", "AVTransport", ""));
        added(3);
        mode("NORMAL");
    }

    @AfterEach
    void stop() {
        harness.close();
    }

    private void added(int count) {
        speaker.answer("AddURIToQueue", SoapAnswers.response("AddURIToQueue", "AVTransport",
            "<FirstTrackNumberEnqueued>" + FIRST + "</FirstTrackNumberEnqueued><NumTracksAdded>" + count
                + "</NumTracksAdded>"));
    }

    private void mode(String name) {
        speaker.answer(GET, SoapAnswers.response(GET, "AVTransport",
            "<PlayMode>" + name + "</PlayMode><RecQualityMode>NOT_IMPLEMENTED</RecQualityMode>"));
    }

    private static ItemTarget playlist(Shuffle shuffle) {
        return new ItemTarget(new MusicItem(MusicItem.Provider.APPLE_MUSIC, MusicItem.Type.PLAYLIST, PLAYLIST),
            "Dinner", shuffle);
    }

    /** A chooser that always picks the given place among the added tracks, and notes what it chose from. */
    private IntUnaryOperator picking(int place) {
        return bound -> {
            bounds.add(bound);
            return place;
        };
    }

    private CallResult<Void> play(Shuffle shuffle, int place) {
        return play(shuffle, place, Deadlines.fixed(harness.later()));
    }

    private CallResult<Void> play(Shuffle shuffle, int place, Deadlines deadlines) {
        return new ItemPlays(harness.calls(), new ItemQueueCalls(harness.calls()), picking(place)).play(PLAYER, playlist(shuffle),
            Deadlines.fixed(harness.later()), deadlines);
    }

    private List<String> actions() {
        return speaker.requests().stream().map(request -> {
            String header = request.soapAction();
            return header.substring(header.lastIndexOf('#') + 1, header.lastIndexOf('"'));
        }).toList();
    }

    private String argument(String action, String name) {
        String body = speaker.requests().get(actions().indexOf(action)).body();
        return body.substring(body.indexOf("<" + name + ">") + name.length() + 2, body.indexOf("</" + name + ">"));
    }

    @ParameterizedTest
    @CsvSource({
        "NORMAL, ON, SHUFFLE_NOREPEAT",
        "REPEAT_ALL, ON, SHUFFLE",
        "REPEAT_ONE, ON, SHUFFLE_REPEAT_ONE",
        "SHUFFLE_NOREPEAT, ON,",
        "SHUFFLE, ON,",
        "SHUFFLE_REPEAT_ONE, ON,",
        "NORMAL, OFF,",
        "REPEAT_ALL, OFF,",
        "REPEAT_ONE, OFF,",
        "SHUFFLE_NOREPEAT, OFF, NORMAL",
        "SHUFFLE, OFF, REPEAT_ALL",
        "SHUFFLE_REPEAT_ONE, OFF, REPEAT_ONE"})
    void theModeSetKeepsTheRepeatAndAModeThatAlreadyMatchesIsNotSet(String current, Shuffle asked, String set) {
        mode(current);

        assertThat(play(asked, 0)).isEqualTo(new CallResult.Ok<Void>(null));

        if (set == null) {
            assertThat(actions()).containsExactly("AddURIToQueue", "SetAVTransportURI", GET, "Seek", "Play",
                "RemoveTrackRangeFromQueue");
        } else {
            assertThat(actions()).containsExactly("AddURIToQueue", "SetAVTransportURI", GET, SET, "Seek", "Play",
                "RemoveTrackRangeFromQueue");
            assertThat(argument(SET, "NewPlayMode")).isEqualTo(set);
            assertThat(argument(SET, "InstanceID")).isEqualTo("0");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"NORMAL", "REPEAT_ALL", "REPEAT_ONE", "SHUFFLE_NOREPEAT", "SHUFFLE",
        "SHUFFLE_REPEAT_ONE"})
    void aPlayThatSaysNothingOfShuffleNeitherReadsNorSetsTheModeAndStartsOnTheFirst(String current) {
        mode(current);

        assertThat(play(Shuffle.LEFT_ALONE, 2)).isEqualTo(new CallResult.Ok<Void>(null));

        assertThat(actions()).containsExactly("AddURIToQueue", "SetAVTransportURI", "Seek", "Play",
            "RemoveTrackRangeFromQueue");
        assertThat(argument("Seek", "Target")).isEqualTo("7");
        assertThat(bounds).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"3, 0, 7", "3, 2, 9", "1, 0, 7"})
    void aShuffledPlayStartsOnTheChosenAddedTrackAndStillRemovesExactlyTheOldOnes(int count, int place,
                                                                                String target) {
        added(count);

        play(Shuffle.ON, place);

        assertThat(bounds).containsExactly(count);
        assertThat(argument("Seek", "Target")).isEqualTo(target);
        assertThat(argument("RemoveTrackRangeFromQueue", "StartingIndex")).isEqualTo("1");
        assertThat(argument("RemoveTrackRangeFromQueue", "NumberOfTracks")).isEqualTo("6");
    }

    @Test
    void withShuffleOffThePlayStartsOnTheFirstAddedTrack() {
        play(Shuffle.OFF, 2);

        assertThat(argument("Seek", "Target")).isEqualTo("7");
        assertThat(bounds).isEmpty();
    }

    /** The real chooser, through the whole client: whatever it picks is one of the added tracks. */
    @Test
    void theRunningClientSeeksOneOfTheAddedTracks() {
        Deadlines later = Deadlines.fixed(harness.later());

        harness.calls().playItem(PLAYER, playlist(Shuffle.ON), later, later);

        assertThat(argument("Seek", "Target")).isIn("7", "8", "9");
    }

    @Test
    void theRunningChooserStaysBelowItsBound() {
        assertThat(ItemPlays.RANDOM_TRACK.applyAsInt(1)).isZero();
    }

    @ParameterizedTest
    @CsvSource({"ON", "OFF"})
    void anUnknownModeSetsNothingAndIsLoggedWithoutTheItemAndTheMusicPlays(Shuffle asked) {
        mode("zz-mode");

        try (LogCapture log = new LogCapture(ItemPlays.class)) {
            assertThat(play(asked, 1)).isEqualTo(new CallResult.Ok<Void>(null));

            assertThat(log.messages()).singleElement().asString().contains("unknown play mode")
                .doesNotContain(PLAYLIST).doesNotContain("Dinner").doesNotContain("zz-mode");
        }
        assertThat(actions()).containsExactly("AddURIToQueue", "SetAVTransportURI", GET, "Seek", "Play",
            "RemoveTrackRangeFromQueue");
        assertThat(argument("Seek", "Target")).isEqualTo(asked == Shuffle.ON ? "8" : "7");
    }

    private static List<FakeSpeaker.Answer> answeredButNoUse(String action) {
        return List.of(new FakeSpeaker.Answer(500, Fixtures.text("soap/fault-800.xml")),
            new FakeSpeaker.Answer(500, "not a fault"),
            new FakeSpeaker.Answer(200, "not xml"),
            new FakeSpeaker.Answer(200, SoapAnswers.response("Other", "AVTransport", "")));
    }

    static Stream<Arguments> refusals() {
        return Stream.of(GET, SET).flatMap(action -> answeredButNoUse(action).stream()
            .map(answer -> Arguments.of(action, answer)));
    }

    @ParameterizedTest
    @MethodSource("refusals")
    void aRefusalOrAnUnreadableAnswerIsLoggedAndTheItemStillPlaysShuffled(String action, FakeSpeaker.Answer answer) {
        speaker.always(action, answer);

        try (LogCapture log = new LogCapture(ItemPlays.class)) {
            assertThat(play(Shuffle.ON, 2)).isEqualTo(new CallResult.Ok<Void>(null));

            assertThat(log.messages()).singleElement().asString().contains("without its shuffle")
                .doesNotContain(PLAYLIST).doesNotContain("Dinner");
        }
        assertThat(actions()).endsWith(action, "Seek", "Play", "RemoveTrackRangeFromQueue");
        assertThat(argument("Seek", "Target")).isEqualTo("9");
        assertThat(argument("RemoveTrackRangeFromQueue", "NumberOfTracks")).isEqualTo("6");
    }

    @Test
    void anAnswerWithNoPlayModeSetsNothingAndTheItemStillPlays() {
        speaker.answer(GET, SoapAnswers.response(GET, "AVTransport", ""));

        assertThat(play(Shuffle.ON, 0)).isEqualTo(new CallResult.Ok<Void>(null));

        assertThat(actions()).containsSubsequence(GET, "Seek", "Play").doesNotContain(SET);
    }

    static Stream<Arguments> silences() {
        return Stream.of(GET, SET).flatMap(action -> {
            Step step = action.equals(GET) ? Step.TRANSPORT_SETTINGS : Step.SET_PLAY_MODE;
            return Stream.of(
                Arguments.of(action, step, new FakeSpeaker.Reset(), "unreachable"),
                Arguments.of(action, step, new FakeSpeaker.Answer(403, ""), "api-disabled"));
        });
    }

    @ParameterizedTest
    @MethodSource("silences")
    void aSpeakerThatDoesNotAnswerFailsThePlayAtThatStepWithTheOldTracksLeft(String action, Step step,
                                                                           FakeSpeaker.Reply reply, String kind) {
        speaker.always(action, reply);

        CallResult<Void> result = play(Shuffle.ON, 0);

        assertThat(result.kind()).isEqualTo(kind);
        assertThat(((CallResult.Failure<Void>) result).step()).isEqualTo(step);
        assertThat(actions()).endsWith(action).doesNotContain("Seek", "Play", "RemoveTrackRangeFromQueue");
    }

    /** The deadline of one of the two calls has passed: the one asked for after {@code sent} requests. */
    @ParameterizedTest
    @CsvSource({"2, TRANSPORT_SETTINGS", "3, SET_PLAY_MODE"})
    void aModeCallThatRunsOutOfTimeFailsThePlayAtThatStep(int sent, Step step) {
        Deadline passed = Deadline.after(Ticker.system(), Duration.ZERO);
        Deadlines deadlines = () -> actions().size() == sent ? passed : harness.later();

        CallResult<Void> result = play(Shuffle.ON, 0, deadlines);

        assertThat(result.kind()).isEqualTo("timed-out");
        assertThat(((CallResult.Failure<Void>) result).step()).isEqualTo(step);
        assertThat(actions()).hasSize(sent).doesNotContain("Seek", "Play");
    }

    @Test
    void eachCallAsksForItsOwnDeadline() {
        List<Integer> asked = new ArrayList<>();
        Deadlines deadlines = () -> {
            asked.add(actions().size());
            return harness.later();
        };

        play(Shuffle.ON, 0, deadlines);

        assertThat(asked).containsExactly(1, 2, 3, 4, 5, 6);
    }
}
