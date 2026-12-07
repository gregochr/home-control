package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Deadlines;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.StreamTarget;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The write calls of the linked transport: they go to the room's own player and feed its health. */
class LinkedTransportWritesTest {

    private LinkRig rig;

    @BeforeEach
    void start() {
        rig = new LinkRig(1, 2);
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    private static <T> T value(CallResult<T> result) {
        assertThat(result).isInstanceOf(CallResult.Ok.class);
        return ((CallResult.Ok<T>) result).value();
    }

    @Test
    void theWritesOfTheTopologyCommandsGoToTheRoomsOwnPlayerAndFeedItsHealth() {
        String empty = "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\"/>";
        rig.speaker(1).answer("SetAVTransportURI", Fixtures.text("soap/set-av-transport-uri-response.xml"));
        rig.speaker(1).answer("Play", Fixtures.text("soap/play-response.xml"));
        rig.speaker(1).answer("BecomeCoordinatorOfStandaloneGroup",
            Fixtures.text("soap/become-standalone-response.xml"));
        rig.speaker(1).answer("Browse", SoapAnswers.browseOf(empty, 0, 0));

        value(rig.transport.join(rig.player(1), rig.player(2), rig.later()));
        value(rig.transport.leave(rig.player(1), rig.later()));
        value(rig.transport.playStream(rig.player(1), new StreamTarget("https://h.example.com/a", "Stream 1"),
            Deadlines.fixed(rig.later())));
        Deadlines later = Deadlines.fixed(rig.later());
        assertThat(value(rig.transport.playFavourite(rig.player(1), "unknown", later)).kind())
            .isEqualTo(FavouritePlay.Kind.GONE);

        assertThat(rig.transport.status(rig.player(1)).online()).isTrue();
        assertThat(rig.speaker(2).requests()).isEmpty();
    }
}
