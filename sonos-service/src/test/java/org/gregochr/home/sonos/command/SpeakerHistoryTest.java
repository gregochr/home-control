package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.sonos.command.SpeakerHistory.Change;
import org.gregochr.home.sonos.device.TransportState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Which of a speaker's reports are someone's doing and which are our own load's (docs/STEP-11.md 3.5). */
class SpeakerHistoryTest {

    private static final String OLD = "x-sonosapi-stream:s1?sid=254";
    private static final String NEW = "x-rincon-mp3radio://" + "192.0.2.1:8791/radio/new";

    private final SpeakerHistory speaker = new SpeakerHistory();
    private long number;

    private Change reports(TransportState state, String uri) {
        number++;
        return speaker.observed(state, new Mark(number, number), uri);
    }

    private void load(boolean took) {
        speaker.begin(NEW, OLD);
        speaker.end(took, true);
    }

    @Test
    void theLoadsOwnStopBeforeItsPlayIsNobodys() {
        speaker.begin(NEW, OLD);

        assertThat(reports(TransportState.STOPPED, NEW)).isEqualTo(Change.NONE);
    }

    @Test
    void aStopAfterTheLoadWasSeenToStartIsSomeonesThoughThePlayIsNotAnswered() {
        speaker.begin(NEW, OLD);
        reports(TransportState.TRANSITIONING, NEW);

        assertThat(reports(TransportState.STOPPED, NEW)).isEqualTo(Change.STOPPED);
    }

    @Test
    void theFirstStopAfterALoadThatTookWithItsOwnNeverSeenIsDoubtedOnce() {
        load(true);

        assertThat(reports(TransportState.STOPPED, NEW)).isEqualTo(Change.DOUBTED);
        assertThat(speaker.doubt()).map(Mark::seq).contains(number);
        assertThat(speaker.judged(speaker.doubt().orElseThrow())).isTrue();
        assertThat(reports(TransportState.STOPPED, NEW)).isEqualTo(Change.NONE);
        assertThat(speaker.doubt()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"TRANSITIONING", "PLAYING"})
    void aRoomSeenMovingAfterAllSettlesTheDoubt(String state) {
        load(true);
        reports(TransportState.STOPPED, NEW);

        reports(TransportState.valueOf(state), NEW);

        assertThat(speaker.doubt()).isEmpty();
    }

    @Test
    void aStopAfterTheLoadsOwnWasSeenIsSomeonesWithNoDoubt() {
        speaker.begin(NEW, OLD);
        reports(TransportState.STOPPED, NEW);
        speaker.end(true, true);

        assertThat(reports(TransportState.STOPPED, NEW)).isEqualTo(Change.STOPPED);
        assertThat(speaker.doubt()).isEmpty();
    }

    @Test
    void theFirstStopShowingAFailedLoadsOwnAddressIsThatLoads() {
        reports(TransportState.PLAYING, OLD);
        load(false);
        reports(TransportState.TRANSITIONING, NEW);

        assertThat(reports(TransportState.STOPPED, NEW)).isEqualTo(Change.NONE);
        reports(TransportState.TRANSITIONING, NEW);
        assertThat(reports(TransportState.STOPPED, NEW)).isEqualTo(Change.STOPPED);
    }

    @Test
    void aPlayAfterAStopIsAStartAndTheStopItFollowedIsToldOnce() {
        reports(TransportState.PLAYING, NEW);
        reports(TransportState.STOPPED, NEW);
        long stopped = number;
        reports(TransportState.TRANSITIONING, NEW);

        assertThat(reports(TransportState.PLAYING, NEW)).isEqualTo(Change.PLAYING);
        assertThat(speaker.playing(new Mark(0, 0), false).changed()).isTrue();
        assertThat(speaker.playing(new Mark(0, 0), false).quietSeen()).isEqualTo(stopped);
    }

    @Test
    void aPlayOfOurOwnLoadIsReportedForTheRecordToJudge() {
        reports(TransportState.PLAYING, OLD);
        reports(TransportState.STOPPED, OLD);
        speaker.begin(NEW, OLD);

        assertThat(reports(TransportState.PLAYING, NEW)).isEqualTo(Change.PLAYING);
    }
}
