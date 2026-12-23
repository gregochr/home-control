package org.gregochr.home.sonos.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The exact bounds of what counts as coming like a broadcast. */
class PaceTest {

    private static final long SECOND = 1_000_000_000L;

    private static long seconds(long count) {
        return count * SECOND;
    }

    @Test
    void fortySecondsAheadIsStillABurstAndAnyMoreIsNot() {
        assertThat(new Pace(0, 0).judge(seconds(40), 0, 100)).isEmpty();
        assertThat(new Pace(0, 0).judge(seconds(40) + 1, 0, 100)).contains(Verdict.UNSUITABLE);
    }

    @Test
    void sixtyFourKilobytesWithoutAFrameIsStillAllowedAndAByteMoreIsNot() {
        assertThat(new Pace(0, 0).judge(0, 0, Pace.FRAMELESS_MOST)).isEmpty();
        assertThat(new Pace(0, 0).judge(0, 0, Pace.FRAMELESS_MOST + 1)).contains(Verdict.UNSUITABLE);
    }

    @Test
    void thePaceIsMeasuredFromTheFirstAudioAfterTheBurstTimeForEightSeconds() {
        Pace pace = new Pace(0, 0);
        assertThat(pace.judge(seconds(15), Pace.BURST_TIME.toNanos(), 1)).isEmpty();
        assertThat(pace.judge(seconds(23), seconds(11) - 1, 1)).isEmpty();
        assertThat(pace.judge(seconds(23), seconds(11), 1)).contains(Verdict.SUITABLE);
    }

    @ParameterizedTest(name = "nothing yet at {0} ns")
    @CsvSource({"2999999999, 1000000000", "3000000000, 0"})
    void theMeasurementDoesNotStartBeforeTheBurstIsOverAndThereIsAudio(long at, long audio) {
        Pace pace = new Pace(0, 0);
        assertThat(pace.judge(audio, at, 1)).isEmpty();
        // Had it started then, 8 s later it would have been judged.
        assertThat(pace.judge(seconds(15), seconds(12), 1)).isEmpty();
    }

    @ParameterizedTest(name = "{0} ms of audio in 8 s")
    @CsvSource({"3999, UNSUITABLE", "4000, SUITABLE", "16000, SUITABLE", "16001, UNSUITABLE"})
    void halfToTwiceTheSpeedItPlaysIsSuitable(long millis, Verdict expected) {
        Pace pace = new Pace(0, 0);
        pace.judge(seconds(1), seconds(3), 1);
        assertThat(pace.judge(seconds(1) + Duration.ofMillis(millis).toNanos(), seconds(11), 1)).contains(expected);
    }
}
