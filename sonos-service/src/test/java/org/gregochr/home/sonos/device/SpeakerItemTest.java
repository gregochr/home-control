package org.gregochr.home.sonos.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.gregochr.home.platform.core.media.MusicItem;
import org.junit.jupiter.api.Test;

/** Which providers' items a speaker can queue. */
class SpeakerItemTest {

    @Test
    void onlyAppleMusicIsQueued() {
        assertThat(SpeakerItem.plays(MusicItem.Provider.APPLE_MUSIC)).isTrue();
        assertThat(SpeakerItem.plays(MusicItem.Provider.GLOBAL_PLAYER)).isFalse();
        assertThatIllegalArgumentException().isThrownBy(() -> SpeakerItem.of(
            new MusicItem(MusicItem.Provider.GLOBAL_PLAYER, MusicItem.Type.STATION, "global_svc_374")));
    }
}
