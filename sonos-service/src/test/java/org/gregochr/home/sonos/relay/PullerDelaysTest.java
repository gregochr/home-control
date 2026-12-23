package org.gregochr.home.sonos.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;

import org.gregochr.home.sonos.relay.Frames.Codec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Which connections start the reconnect delays again. Three refusals come first, so that the time from the fourth
 * open to the fifth is how long the fourth lasted and the delay after it: nothing if the delays started again, and
 * 2 s if not.
 */
class PullerDelaysTest {

    private static final byte[] SOME = Frames.audio(Codec.AAC, 3, 20);

    private final Rig rig = new Rig();

    @AfterEach
    void stop() {
        rig.close();
    }

    private ScriptedUpstream.Connection fourth() {
        for (int refused = 0; refused < 3; refused++) {
            rig.upstream.connection().refused();
        }
        return rig.upstream.connection();
    }

    private Duration fromTheFourthToTheFifth() {
        ScriptedUpstream.Connection fifth = rig.upstream.connection();
        rig.station().listen(Rig.SPEAKER).orElseThrow();
        fifth.awaitParked();
        List<Long> ticks = rig.upstream.openTicks();
        return Duration.ofNanos(ticks.get(4) - ticks.get(3));
    }

    @Test
    void aConnectionWithAudioThatLastedTwoSecondsStartsTheDelaysAgain() {
        fourth().data(SOME).data(SOME, Duration.ofSeconds(2)).end();
        assertThat(fromTheFourthToTheFifth()).isEqualTo(Duration.ofSeconds(2));
    }

    @Test
    void aConnectionWithAudioThatWasCutStartsThemAgainToo() {
        fourth().data(SOME).data(SOME, Duration.ofSeconds(2)).silence();
        assertThat(fromTheFourthToTheFifth()).isEqualTo(Duration.ofSeconds(2).plus(Puller.SILENCE_MOST));
    }

    @Test
    void aConnectionThatLastedLessThanTwoSecondsDoesNot() {
        fourth().data(SOME).data(SOME, Duration.ofSeconds(2).minusNanos(1)).end();
        assertThat(fromTheFourthToTheFifth()).isEqualTo(Duration.ofSeconds(4).minusNanos(1));
    }

    @Test
    void aConnectionThatLastedButBroughtNoAudioDoesNot() {
        fourth().data(new byte[100], Duration.ofSeconds(3)).end();
        assertThat(fromTheFourthToTheFifth()).isEqualTo(Duration.ofSeconds(5));
    }
}
