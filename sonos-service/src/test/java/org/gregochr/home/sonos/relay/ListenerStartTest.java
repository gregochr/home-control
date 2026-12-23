package org.gregochr.home.sonos.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.gregochr.home.sonos.relay.Frames.Codec;
import org.junit.jupiter.api.Test;

/** Where a listener that came before any audio starts. */
class ListenerStartTest {

    @Test
    void aListenerThatLookedBeforeThereWasAudioStillStartsFifteenSecondsBack() {
        try (Rig rig = new Rig()) {
            Listener listener = new Listener(rig.station(), Rig.SPEAKER);
            AudioRing ring = new AudioRing(1 << 20, Duration.ofHours(1));
            assertThat(listener.read(ring)).isNull();
            byte[] audio = Frames.audio(Codec.AAC, 1, 400);
            ring.append(audio, 0, audio.length);
            // 15 s is 234 whole frames of 64 ms.
            assertThat(listener.read(ring).audio())
                .startsWith(Frames.slice(audio, 166 * Codec.AAC.length(), 167 * Codec.AAC.length()));
        }
    }
}
