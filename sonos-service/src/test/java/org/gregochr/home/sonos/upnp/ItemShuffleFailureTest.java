package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Deadlines;
import org.gregochr.home.sonos.device.Shuffle;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

/** What a failure of either call on the play mode does to the play (docs/STEP-12.md section 5). */
class ItemShuffleFailureTest extends ItemShuffleTestBase {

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
}
