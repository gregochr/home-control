package org.gregochr.home.sonos.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.time.Duration;

import org.gregochr.home.sonos.relay.Frames.Codec;
import org.junit.jupiter.api.Test;

/** The splice by elapsed time and what a station remembers. */
class PureRulesTest {

    private static final int FRAME = Codec.AAC.length();

    private static int splice(byte[] data, long missingFrames, long extraNanos) {
        return Splice.position(data, data.length, missingFrames * Codec.AAC.nanos() + extraNanos);
    }

    @Test
    void theSpliceLeavesTheMissingTimeToTheNearestWholeFrame() {
        byte[] data = Frames.audio(Codec.AAC, 1, 100);
        assertThat(splice(data, 10, 0)).isEqualTo(90 * FRAME);
        assertThat(splice(data, 10, Codec.AAC.nanos() / 2 - 1)).isEqualTo(90 * FRAME);
        assertThat(splice(data, 10, Codec.AAC.nanos() / 2 + 1)).isEqualTo(89 * FRAME);
        assertThat(splice(data, 0, 0)).isEqualTo(100 * FRAME);
        assertThat(splice(data, 500, 0)).isZero();
    }

    @Test
    void theSpliceStartsOnAFrameThoughTheDataDoesNot() {
        byte[] data = Frames.slice(Frames.audio(Codec.AAC, 1, 10), 60, 10 * FRAME - 60);
        assertThat(splice(data, 500, 0)).isEqualTo(FRAME - 60);
    }

    @Test
    void dataWithNoFramesHasNoPlaceToSplice() {
        assertThat(splice(new byte[1_000], 1, 0)).isEqualTo(-1);
    }

    @Test
    void failedJoinsAreForgottenAfterTenMinutes() {
        History history = new History();
        long minute = Duration.ofMinutes(1).toNanos();
        history.joinFailed(0);
        history.joinFailed(minute);
        assertThat(history.failedJoins(10 * minute - 1)).isEqualTo(2);
        assertThat(history.failedJoins(10 * minute)).isEqualTo(1);
        assertThat(history.failedJoins(11 * minute)).isZero();
    }

    @Test
    void onlyTheLatestEndingsAreKept() {
        History history = new History();
        InetAddress from = InetAddress.getLoopbackAddress();
        for (int tick = 0; tick <= History.ENDINGS_KEPT; tick++) {
            history.ended(new Ending(from, EndReason.CLIENT_CLOSED, tick));
        }
        assertThat(history.endings()).hasSize(History.ENDINGS_KEPT);
        assertThat(history.endings().getFirst().tick()).isEqualTo(1);
    }
}
