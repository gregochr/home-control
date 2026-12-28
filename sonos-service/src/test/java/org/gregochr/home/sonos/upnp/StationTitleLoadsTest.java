package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.sonos.device.Deadlines;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.GlobalPlayer;
import org.gregochr.home.sonos.device.RelaySource;
import org.gregochr.home.sonos.testing.CallsHarness;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.SoapMetadata;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A station's title in the requests of a play through the relay and of a later load of it (a recovery): the writer's
 * end of what {@code ItemTitleOnTheWireTest} starts and the relay tests carry to a reload.
 */
class StationTitleLoadsTest {

    private static final String TITLE = "Tom & \"Jerry\" <b>'s</b> ]]> \uD83C\uDFA7";
    private static final String RELAY = "x-rincon-mp3radio://192.0.2.20:8791/radio/global_svc_901";

    private CallsHarness harness;
    private FakeSpeaker speaker;

    @BeforeEach
    void start() {
        harness = new CallsHarness();
        speaker = harness.speaker();
        speaker.answer("SetAVTransportURI", Fixtures.text("soap/set-av-transport-uri-response.xml"));
        speaker.answer("Play", Fixtures.text("soap/play-response.xml"));
    }

    @AfterEach
    void stop() {
        harness.close();
    }

    private static Favourite station() {
        return GlobalPlayer.station("global_svc_901", TITLE, null);
    }

    private String sentTitle() {
        return SoapMetadata.title(speaker.requests().get(0).body(), "CurrentURIMetaData");
    }

    @Test
    void aStationWithAFavouritesPictureIsSentWithIt() {
        harness.calls().load(CallsHarness.PLAYER, GlobalPlayer.station("global_svc_901", "Calm", "/getaa?s=2&u=a"),
            null, true, Deadlines.fixed(harness.later()));

        assertThat(SoapMetadata.text(speaker.requests().get(0).body(), "CurrentURIMetaData",
            "urn:schemas-upnp-org:metadata-1-0/upnp/", "albumArtURI")).isEqualTo("/getaa?s=2&u=a");
    }

    @Test
    void aStationThroughTheRelayIsGivenTheTitle() {
        harness.calls().playStation(CallsHarness.PLAYER, station(), new RelaySource(station().uri(), RELAY),
            Deadlines.fixed(harness.later()));

        assertThat(sentTitle()).isEqualTo(TITLE);
    }

    @Test
    void aLaterLoadOfAStationIsGivenTheTitle() {
        harness.calls().load(CallsHarness.PLAYER, station(), null, true, Deadlines.fixed(harness.later()));

        assertThat(sentTitle()).isEqualTo(TITLE);
    }
}
