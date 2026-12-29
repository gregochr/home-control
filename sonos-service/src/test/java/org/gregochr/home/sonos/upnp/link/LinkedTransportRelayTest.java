package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.GlobalPlayer;
import org.gregochr.home.sonos.device.Playing;
import org.gregochr.home.sonos.device.RelaySource;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.upnp.SonosCalls;
import org.gregochr.home.sonos.upnp.SpeakerClient;
import org.gregochr.home.sonos.upnp.TransportStates;
import org.gregochr.home.sonos.upnp.ZoneGroupStateParser;
import org.junit.jupiter.api.Test;

class LinkedTransportRelayTest {

    private static final String RELAY = "x-rincon-mp3radio://192.0.2.1:8791/radio/x";

    @Test
    void theRelaysCallsGoToTheCoordinatorAndItsLoadFeedsItsHealth() {
        Favourite favourite = new Favourite("FV:2/1", "Radio One", FavouriteType.INSTANT_PLAY,
            "x-sonosapi-stream:s1", "<DIDL/>", "object.item.audioItem.audioBroadcast");

        try (LinkRig rig = new LinkRig(1, 2)) {
            rig.speaker(1).answer("SetAVTransportURI", Fixtures.text("soap/set-av-transport-uri-response.xml"));
            assertThat(rig.transport.playing(rig.player(1), rig::later)).isInstanceOf(CallResult.Ok.class);
            rig.transport.load(rig.player(1), favourite, RELAY, false, rig::later);
            rig.transport.clear(rig.player(1), rig.later());
            assertThat(rig.transport.playStation(rig.player(1), GlobalPlayer.station("global_svc_901", "", null),
                null, rig::later)).isNotNull();
            rig.transport.playFavourite(rig.player(1), "0123456789abcdef",
                new RelaySource("x-sonosapi-stream:s1", RELAY), rig::later);

            assertThat(rig.speaker(1).requests()).isNotEmpty();
            assertThat(rig.speaker(2).requests()).isEmpty();
            assertThat(rig.transport.status(rig.player(1)).online()).isTrue();
        }
    }

    @Test
    void aReadOfWhatPlaysAnswersWithoutTheHealthMonitor() throws Exception {
        try (LinkRig rig = new LinkRig(1)) {
            CompletableFuture<CallResult<Playing>> read = new CompletableFuture<>();
            synchronized (rig.health) {
                Thread.ofPlatform().daemon()
                    .start(() -> read.complete(rig.transport.playing(rig.player(1), rig::later)));
                assertThat(read.get(TestPatience.NETWORK.toMillis(), TimeUnit.MILLISECONDS))
                    .isInstanceOf(CallResult.Ok.class);
            }
        }
    }

    @Test
    void aSpeakerUnreachableForAReadOfWhatPlaysIsMarkedOfflineByTheNextNotedCall() {
        try (LinkRig rig = new LinkRig(1)) {
            rig.health.reachable(rig.player(1), rig.health.mark(rig.player(1)));
            rig.speaker(1).close();

            assertThat(rig.transport.playing(rig.player(1), rig::later)).isInstanceOf(CallResult.Unreachable.class);

            assertThat(rig.transport.status(rig.player(1)).online()).isTrue();
            assertThat(rig.topologyTriggers).hasValue(1);
            rig.transport.transportInfo(rig.player(1), rig.later());
            assertThat(rig.transport.status(rig.player(1)).online()).isFalse();
        }
    }

    @Test
    void clearingAndLoadingGiveBackWhatTheSpeakerSaid() {
        Favourite favourite = new Favourite("FV:2/1", "Radio One", FavouriteType.INSTANT_PLAY,
            "x-sonosapi-stream:s1", "<DIDL/>", "object.item.audioItem.audioBroadcast");
        try (LinkRig rig = new LinkRig(1)) {
            rig.speaker(1).close();

            assertThat(rig.transport.clear(rig.player(1), rig.later())).isInstanceOf(CallResult.Unreachable.class);
            assertThat(rig.transport.load(rig.player(1), favourite, RELAY, false, rig::later))
                .isInstanceOf(CallResult.Unreachable.class);
        }
    }

    private static LinkedTransport transport(LinkRig rig, SpeakerClient client) {
        SonosCalls calls = new SonosCalls(client, rig.cache, new ZoneGroupStateParser(address -> true),
            new TransportStates());
        return new LinkedTransport(calls, rig.health, rig.cache, rig.hub, key -> { }, () -> { }, Optional::empty,
            () -> null, () -> null);
    }
}
