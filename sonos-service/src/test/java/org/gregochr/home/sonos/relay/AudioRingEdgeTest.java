package org.gregochr.home.sonos.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.gregochr.home.sonos.relay.Frames.Codec;
import org.junit.jupiter.api.Test;

/** What the ring forgets, what it keeps, and where its titles are after either. */
class AudioRingEdgeTest {

    private static final int FRAME = Codec.AAC.length();
    private static final Duration LONG = Duration.ofHours(1);

    private static void append(AudioRing ring, byte[] data) {
        ring.append(data, 0, data.length);
    }

    private static byte[] frames(int seed, int count) {
        return Frames.audio(Codec.AAC, seed, count);
    }

    @Test
    void clearingForgetsTheFramesAndTheTitlesToo() {
        AudioRing ring = new AudioRing(1 << 20, LONG);
        ring.title("old");
        append(ring, frames(1, 3));
        ring.clear();
        append(ring, frames(2, 3));
        assertThat(ring.startPosition(LONG)).isEqualTo(3L * FRAME);
        assertThat(ring.read(ring.base(), 10_000).title()).isEmpty();
    }

    @Test
    void droppingAPartFrameLeavesEarlierTitlesWhereTheyWere() {
        AudioRing ring = new AudioRing(1 << 20, LONG);
        ring.title("one");
        append(ring, frames(1, 2));
        ring.title("two");
        append(ring, frames(2, 2));
        ring.dropPartialFrame();
        assertThat(ring.read(0, 10_000).title()).isEqualTo("one");
        assertThat(ring.read(0, 10_000).audio()).hasSize(2 * FRAME);
        assertThat(ring.read(2L * FRAME, 10_000).title()).isEqualTo("two");
    }

    @Test
    void droppingAPartFrameAddsNoTitleWhereNoneWasDropped() {
        AudioRing ring = new AudioRing(1 << 20, LONG);
        append(ring, frames(1, 2));
        append(ring, Frames.slice(frames(2, 1), 0, 100));
        ring.dropPartialFrame();
        append(ring, frames(3, 2));
        assertThat(ring.read(0, 10_000).title()).isEmpty();
        assertThat(ring.read(0, 10_000).audio()).hasSize(4 * FRAME);
    }

    @Test
    void ofTheTitlesAmongDroppedBytesTheNewestMovesBack() {
        AudioRing ring = new AudioRing(1 << 20, LONG);
        append(ring, frames(1, 2));
        byte[] part = frames(2, 1);
        append(ring, Frames.slice(part, 0, 50));
        ring.title("earlier");
        append(ring, Frames.slice(part, 50, 100));
        ring.title("newest");
        ring.dropPartialFrame();
        append(ring, frames(3, 2));
        assertThat(ring.read(2L * FRAME, 10_000).title()).isEqualTo("newest");
    }

    @Test
    void theSameTitleSaidAgainDoesNotSplitTheAudio() {
        AudioRing ring = new AudioRing(1 << 20, LONG);
        ring.title("one");
        append(ring, frames(1, 2));
        ring.title("one");
        append(ring, frames(2, 2));
        assertThat(ring.read(0, 10_000).audio()).hasSize(4 * FRAME);
    }

    @Test
    void aTitleIsKeptWhileAnyOfItsAudioIsAndForgottenAfter() {
        AudioRing ring = new AudioRing(20 * FRAME, LONG);
        ring.title("one");
        append(ring, frames(1, 10));
        ring.title("two");
        append(ring, frames(2, 15));
        // Five frames have gone; five of the first title's are left.
        assertThat(ring.read(ring.base(), 10_000).title()).isEqualTo("one");
        assertThat(ring.titlesReplaced(Long.MAX_VALUE / 2)).containsExactly("one");
        append(ring, frames(3, 5));
        assertThat(ring.base()).isEqualTo(10L * FRAME);
        assertThat(ring.read(ring.base(), 10_000).title()).isEqualTo("two");
        assertThat(ring.titlesReplaced(Long.MAX_VALUE / 2)).isEmpty();
    }

    @Test
    void onlyTitlesInForceWithinTheOverlapCountAsReplaced() {
        AudioRing ring = new AudioRing(1 << 20, LONG);
        ring.title("one");
        append(ring, frames(1, 5));
        ring.title("two");
        append(ring, frames(2, 5));
        ring.title("three");
        append(ring, frames(3, 5));
        assertThat(ring.titlesReplaced(FRAME)).isEmpty();
        assertThat(ring.titlesReplaced(5L * FRAME)).containsExactly("two");
        assertThat(ring.titlesReplaced(6L * FRAME)).containsExactly("two");
        assertThat(ring.titlesReplaced(11L * FRAME)).containsExactlyInAnyOrder("one", "two");
    }

    @Test
    void theTitleInForceIsNeverCountedAsReplacedThoughItWasBefore() {
        AudioRing ring = new AudioRing(1 << 20, LONG);
        ring.title("one");
        append(ring, frames(1, 5));
        ring.title("two");
        append(ring, frames(2, 5));
        ring.title("one");
        assertThat(ring.titlesReplaced(10L * FRAME)).containsExactly("two");
    }

    @Test
    void theNewestFrameIsKeptHoweverOldTheBoundMakesIt() {
        AudioRing ring = new AudioRing(1 << 20, Duration.ofNanos(1));
        append(ring, frames(1, 3));
        append(ring, frames(2, 1));
        assertThat(ring.held()).isEqualTo(frames(2, 1));
    }

    @Test
    void aRingWithRoomForLittleMoreThanOneFrameKeepsTheNewestBytes() {
        AudioRing ring = new AudioRing(2 * FRAME + 50, LONG);
        append(ring, frames(1, 2));
        append(ring, Frames.slice(frames(2, 1), 0, 100));
        append(ring, Frames.slice(frames(2, 1), 100, FRAME));
        assertThat(ring.read(ring.base(), 10_000).audio())
            .isEqualTo(Frames.join(Frames.slice(frames(1, 2), FRAME, 2 * FRAME), frames(2, 1)));
    }

    @Test
    void oneFrameAloneMakesRoomForTheBytesThatFollow() {
        AudioRing ring = new AudioRing(2 * FRAME, Duration.ofNanos(1));
        append(ring, frames(1, 2));
        append(ring, new byte[FRAME + 10]);
        assertThat(ring.held()).hasSize(2 * FRAME);
    }

    @Test
    void framesAfterNoiseInTheSameReadAreReadAtOnce() {
        AudioRing ring = new AudioRing(1 << 20, LONG);
        byte[] first = frames(1, 3);
        append(ring, first);
        byte[] second = frames(2, 3);
        append(ring, Frames.join(new byte[41], second));
        assertThat(ring.ready()).isEqualTo(first.length + 41L + second.length);
    }

    @Test
    void aFrameThatIsOnlyItsHeaderIsReadAsSoonAsItIsThere() {
        AudioRing ring = new AudioRing(1 << 20, LONG);
        byte[] empty = Frames.adtsHeader(8, FrameScanner.HEADER_BYTES);
        append(ring, Frames.join(empty, empty));
        append(ring, empty);
        assertThat(ring.ready()).isEqualTo(3L * FrameScanner.HEADER_BYTES);
    }
}
