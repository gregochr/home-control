package org.gregochr.home.sonos.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.gregochr.home.sonos.relay.Frames.Codec;
import org.junit.jupiter.api.Test;

class AudioRingTest {

    private static final int FRAME = Codec.AAC.length();
    private static final Duration LONG = Duration.ofHours(1);

    private static void append(AudioRing ring, byte[] data) {
        for (byte[] part : Frames.chunks(data, 777)) {
            ring.append(part, 0, part.length);
        }
    }

    @Test
    void onlyWholeFramesAreRead() {
        AudioRing ring = new AudioRing(1 << 20, LONG);
        byte[] audio = Frames.audio(Codec.AAC, 1, 3);
        append(ring, Frames.slice(audio, 0, 2 * FRAME + 50));
        assertThat(ring.ready()).isEqualTo(2L * FRAME);
        assertThat(ring.read(0, 10_000).audio()).isEqualTo(Frames.slice(audio, 0, 2 * FRAME));
        assertThat(ring.read(2L * FRAME, 10_000)).isNull();
        append(ring, Frames.slice(audio, 2 * FRAME + 50, audio.length));
        assertThat(ring.read(2L * FRAME, 10_000).audio()).isEqualTo(Frames.slice(audio, 2 * FRAME, audio.length));
    }

    @Test
    void bytesBeforeTheFirstFrameOrBetweenFramesDoNotStopIt() {
        AudioRing ring = new AudioRing(1 << 20, LONG);
        byte[] audio = Frames.audio(Codec.AAC, 1, 5);
        append(ring, Frames.join(new byte[33], audio, new byte[41], audio));
        assertThat(ring.startPosition(LONG)).isEqualTo(33);
        assertThat(ring.ready()).isEqualTo(33L + 41 + 2L * audio.length);
        assertThat(ring.audioNanos()).isEqualTo(10 * Codec.AAC.nanos());
    }

    @Test
    void alongRunOfNoiseIsNotSearchedForEverAndFramesAfterItAreFound() {
        AudioRing ring = new AudioRing(1 << 20, LONG);
        append(ring, new byte[200_000]);
        append(ring, Frames.audio(Codec.AAC, 1, 4));
        assertThat(ring.startPosition(LONG)).isEqualTo(200_000);
    }

    @Test
    void onlyTheLastSecondsOfAudioAreKept() {
        AudioRing ring = new AudioRing(1 << 20, Duration.ofNanos(10 * Codec.AAC.nanos()));
        byte[] audio = Frames.audio(Codec.AAC, 1, 100);
        append(ring, audio);
        assertThat(ring.base()).isEqualTo(90L * FRAME);
        assertThat(ring.held()).isEqualTo(Frames.slice(audio, 90 * FRAME, audio.length));
    }

    @Test
    void theBytesKeptAreBoundedAndAReaderThatFellOutGoesOnFromTheOldestFrame() {
        AudioRing ring = new AudioRing(50 * FRAME + 10, LONG);
        byte[] audio = Frames.audio(Codec.AAC, 1, 500);
        append(ring, audio);
        assertThat(ring.base()).isEqualTo(450L * FRAME);
        assertThat(ring.read(0, FRAME).audio()).isEqualTo(Frames.slice(audio, 450 * FRAME, 451 * FRAME));
        assertThat(ring.held()).isEqualTo(Frames.slice(audio, 450 * FRAME, audio.length));
    }

    @Test
    void noiseIsBoundedInBytesToo() {
        AudioRing ring = new AudioRing(1_000, LONG);
        append(ring, new byte[5_000]);
        assertThat(ring.held()).hasSize(1_000);
        ring.append(new byte[3_000], 0, 3_000);
        assertThat(ring.held()).hasSize(1_000);
        assertThat(ring.end()).isEqualTo(8_000);
    }

    @Test
    void aTailThatSpansWhatHasBeenDiscardedStillJoins() {
        AudioRing ring = new AudioRing(60 * FRAME, LONG);
        byte[] stream = Frames.audio(Codec.AAC, 1, 500);
        int cut = 400 * FRAME + 17;
        append(ring, Frames.slice(stream, 0, cut));
        byte[] replay = Frames.slice(stream, cut - 30_000, stream.length);
        assertThat(new JoinFinder(ring.held()).find(replay, replay.length)).isEqualTo(30_000);
    }

    @Test
    void aNewListenerStartsOnTheFirstFrameWithinTheTimeAsked() {
        AudioRing ring = new AudioRing(1 << 20, LONG);
        append(ring, Frames.audio(Codec.AAC, 1, 100));
        assertThat(ring.startPosition(Duration.ofNanos(10 * Codec.AAC.nanos()))).isEqualTo(90L * FRAME);
        assertThat(ring.startPosition(Duration.ofNanos(10 * Codec.AAC.nanos() - 1))).isEqualTo(91L * FRAME);
    }

    @Test
    void aReadStopsAtATitleChangeAndTheTitleInForceOutlivesWhatIsDiscarded() {
        AudioRing ring = new AudioRing(20 * FRAME, LONG);
        ring.title("one");
        append(ring, Frames.audio(Codec.AAC, 1, 10));
        ring.title("two");
        append(ring, Frames.audio(Codec.AAC, 2, 10));
        ring.title("two");
        assertThat(ring.read(0, 100_000).title()).isEqualTo("one");
        assertThat(ring.read(0, 100_000).audio()).hasSize(10 * FRAME);
        append(ring, Frames.audio(Codec.AAC, 3, 15));
        assertThat(ring.read(ring.base(), 100_000).title()).isEqualTo("two");
        append(ring, Frames.audio(Codec.AAC, 4, 100));
        assertThat(ring.read(ring.base(), 100_000).title()).isEqualTo("two");
    }

    @Test
    void aTitleAmongDroppedBytesMovesBackToTheNewEnd() {
        AudioRing ring = new AudioRing(1 << 20, LONG);
        append(ring, Frames.slice(Frames.audio(Codec.AAC, 1, 3), 0, 2 * FRAME + 100));
        ring.title("late");
        ring.dropPartialFrame();
        assertThat(ring.end()).isEqualTo(2L * FRAME);
        append(ring, Frames.audio(Codec.AAC, 2, 1));
        assertThat(ring.read(2L * FRAME, 10_000).title()).isEqualTo("late");
        assertThat(ring.read(0, 10_000).title()).isEmpty();
    }

    @Test
    void clearingForgetsTheAudioButNotWhereItWas() {
        AudioRing ring = new AudioRing(1 << 20, LONG);
        append(ring, Frames.audio(Codec.AAC, 1, 3));
        ring.clear();
        assertThat(ring.held()).isEmpty();
        assertThat(ring.base()).isEqualTo(3L * FRAME);
        assertThat(ring.audioNanos()).isZero();
        append(ring, Frames.audio(Codec.AAC, 2, 3));
        assertThat(ring.read(0, 10_000).audio()).isEqualTo(Frames.audio(Codec.AAC, 2, 3));
    }

    @Test
    void theStorageNeverExceedsTheBound() {
        AudioRing ring = new AudioRing(200_000, LONG);
        byte[] audio = Frames.audio(Codec.AAC, 1, 5_000);
        for (byte[] part : Frames.chunks(audio, 1_500)) {
            ring.append(part, 0, part.length);
            assertThat(ring.capacity()).isBetween((int) (ring.end() - ring.base()), 200_000);
        }
        assertThat(ring.held()).isEqualTo(Frames.slice(audio, (int) ring.base(), audio.length));
    }
}
