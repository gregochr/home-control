package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.Playing;
import org.gregochr.home.sonos.device.RelaySource;
import org.gregochr.home.sonos.testing.FakeSpeaker;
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
    void aReadOfWhatPlaysThatTimesOutNeverAddsUpToOffline() {
        try (LinkRig rig = new LinkRig(1); SpeakerClient quick = quick(rig)) {
            LinkedTransport impatient = transport(rig, quick);
            rig.health.reachable(rig.player(1));

            timesOut(rig, impatient);
            assertThat(rig.transport.playing(rig.player(1), rig::later)).isInstanceOf(CallResult.Ok.class);
            timesOut(rig, impatient);

            assertThat(rig.transport.status(rig.player(1)).online()).isTrue();
        }
    }

    @Test
    void aReadOfWhatPlaysThatTimesOutDoesNotFollowOnANotedTimeout() {
        try (LinkRig rig = new LinkRig(1); SpeakerClient quick = quick(rig)) {
            rig.health.reachable(rig.player(1));
            rig.health.timedOut(rig.player(1));

            timesOut(rig, transport(rig, quick));

            assertThat(rig.transport.status(rig.player(1)).online()).isTrue();
        }
    }

    @Test
    void aSpeakerUnreachableForAReadOfWhatPlaysIsMarkedOfflineByTheNextNotedCall() {
        try (LinkRig rig = new LinkRig(1)) {
            rig.health.reachable(rig.player(1));
            rig.speaker(1).close();

            assertThat(rig.transport.playing(rig.player(1), rig::later)).isInstanceOf(CallResult.Unreachable.class);

            assertThat(rig.transport.status(rig.player(1)).online()).isTrue();
            assertThat(rig.topologyTriggers).hasValue(1);
            rig.transport.transportInfo(rig.player(1), rig.later());
            assertThat(rig.transport.status(rig.player(1)).online()).isFalse();
        }
    }

    /** A client whose own limit is short, so that a call a speaker does not answer counts as a timeout. */
    private static SpeakerClient quick(LinkRig rig) {
        return new SpeakerClient(rig.ticker, TestPatience.SOCKET, Duration.ofMillis(200), 1_000_000);
    }

    private static LinkedTransport transport(LinkRig rig, SpeakerClient client) {
        SonosCalls calls = new SonosCalls(client, rig.cache, new ZoneGroupStateParser(address -> true),
            new TransportStates());
        return new LinkedTransport(calls, rig.health, rig.cache, rig.hub, key -> { }, () -> { }, Optional::empty,
            () -> null, () -> null);
    }

    private static void timesOut(LinkRig rig, LinkedTransport impatient) {
        FakeSpeaker speaker = rig.speaker(1);
        speaker.once("GetMediaInfo", new FakeSpeaker.Held(speaker.gate(),
            new FakeSpeaker.Answer(200, Fixtures.text("soap/media-info.xml"))));
        assertThat(impatient.playing(rig.player(1), rig::later)).isInstanceOf(CallResult.TimedOut.class);
    }
}
