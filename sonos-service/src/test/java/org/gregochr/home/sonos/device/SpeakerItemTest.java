package org.gregochr.home.sonos.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.gregochr.home.platform.core.media.MusicItem;
import org.junit.jupiter.api.Test;

/** Which providers' items a speaker can play, and how a station is told. */
class SpeakerItemTest {

    @Test
    void everyProviderCanBePlayedAndAStationIsToldByItsNumberAlone() {
        assertThat(SpeakerItem.plays(MusicItem.Provider.APPLE_MUSIC)).isTrue();
        assertThat(SpeakerItem.plays(MusicItem.Provider.GLOBAL_PLAYER)).isTrue();

        SpeakerItem station = SpeakerItem.of(
            new MusicItem(MusicItem.Provider.GLOBAL_PLAYER, MusicItem.Type.STATION, "global_svc_901"));

        assertThat(station.uri()).isEqualTo("x-sonosapi-stream:global_svc_901?sid=279&flags=8292");
        assertThat(station.itemId()).isEqualTo("10092064global_svc_901");
        assertThat(station.upnpClass()).isEqualTo("object.item.audioItem.audioBroadcast");
        assertThat(station.descriptor()).isEqualTo("SA_RINCON71431_");
        assertThat(SpeakerItem.read(station.uri())).map(MusicItem::id).contains("global_svc_901");
        assertThatIllegalArgumentException().isThrownBy(() -> GlobalPlayer.uri("s1"));
    }
}
