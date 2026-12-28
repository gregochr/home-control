package org.gregochr.home.sonos.device;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.platform.core.media.MusicItem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Which addresses name a Global Player station (docs/STEP-12B.md section 3): the reading is strict. */
class GlobalPlayerTest {

    @ParameterizedTest
    @ValueSource(strings = {
        "x-sonosapi-stream:global_svc_901?sid=279&flags=8292",
        "x-sonosapi-stream:global_svc_901?sid=279&flags=40&sn=1",
        "x-sonosapi-stream:global_svc_901?flags=40&sn=1&sid=279"})
    void theStationIsItsServiceAndNumberWhateverElseTheAddressSays(String uri) {
        assertThat(GlobalPlayer.read(uri)).contains(
            new MusicItem(MusicItem.Provider.GLOBAL_PLAYER, MusicItem.Type.STATION, "global_svc_901"));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {
        "",
        "x-sonosapi-stream:global_svc_901",
        "x-sonosapi-stream:global_svc_901?flags=8292",
        "x-sonosapi-stream:global_svc_901?sid=279&sid=279",
        "x-sonosapi-stream:global_svc_901?sid=279&sid=254",
        "x-sonosapi-stream:global_svc_901?sid=279&SID=254",
        "x-sonosapi-stream:global_svc_901?sid=279&sid",
        "x-sonosapi-stream:global_svc_901?sid=254",
        "x-sonosapi-stream:global_svc_901?sid=2790",
        "x-sonosapi-stream:global_svc_901?SID=279",
        "x-sonosapi-stream:global_svc_901?sid=%32%37%39",
        "x-sonosapi-stream:global_svc_901?sid=279&s%69d=254",
        "x-sonosapi-stream:global%5Fsvc%5F901?sid=279",
        "x-sonosapi-stream:GLOBAL_SVC_901?sid=279",
        "X-SONOSAPI-STREAM:global_svc_901?sid=279",
        "x-sonosapi-radio:global_svc_901?sid=279",
        "x-sonosapi-hls:global_svc_901?sid=279",
        "x-sonosapi-stream:global_svc_901/other?sid=279",
        "x-sonosapi-stream:other/global_svc_901?sid=279",
        "x-sonosapi-stream:global_svc_?sid=279",
        "x-sonosapi-stream:global_svc_1234567?sid=279",
        "x-sonosapi-stream:global_svc_9a?sid=279",
        "x-sonosapi-stream:global_svc_901?sid=279#x",
        "x-sonosapi-stream:s901?sid=279",
        "https://stream.example.com/global_svc_901?sid=279",
        "x-sonosapi-stream:global_svc_901?",
        "x-sonosapi-stream:global_svc_901?%",
        "x-sonosapi-stream:global_svc_901?%73id=279",
        "x-sonosapi-stream:global_svc_901?sid=279%",
        "x-sonosapi-stream:global_svc_901?sidx=279",
        "x-sonosapi-stream:global_svc_901?side",
        "x-sonosapi-stream:global_svc_901?%&sid=279"})
    void anythingElseIsNoStation(String uri) {
        assertThat(GlobalPlayer.read(uri)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "x-sonosapi-stream:global_svc_901?sid=279&sidx=254",
        "x-sonosapi-stream:global_svc_901?sid=279&side",
        "x-sonosapi-stream:global_svc_901?side&sid=279",
        "x-sonosapi-stream:global_svc_901?sid=279&si"})
    void aParameterThatOnlyStartsLikeTheServiceSaysNothingOfIt(String uri) {
        assertThat(GlobalPlayer.read(uri)).isPresent();
    }

    @Test
    void theLargestNumberIsSixDigits() {
        assertThat(GlobalPlayer.read("x-sonosapi-stream:global_svc_999999?sid=279")).isPresent();
    }
}
