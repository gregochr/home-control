package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.Reason;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.gregochr.home.sonos.testing.FakeSpeaker.Held;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class LinkedTransportTest {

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
    void theTopologyIsWhatTheCacheHolds() {
        assertThat(rig.transport.topology()).contains(rig.cache.current().orElseThrow());
        assertThat(rig.transport.topology().orElseThrow().players()).hasSize(2);
    }

    @Test
    void everySingleCallGoesToTheRoomsOwnPlayerAndFeedsItsHealth() {
        assertThat(rig.transport.status(rig.player(1)).online()).isFalse();
        assertThat(value(rig.transport.transportInfo(rig.player(1), rig.later()))).isEqualTo(TransportState.PLAYING);
        assertThat(value(rig.transport.volume(rig.player(1), rig.later()))).isEqualTo(25);
        assertThat(value(rig.transport.mute(rig.player(1), rig.later()))).isTrue();
        assertThat(value(rig.transport.outputFixed(rig.player(1), rig.later()))).isFalse();
        PlayerReport media = value(rig.transport.mediaInfo(rig.player(1), rig.later()));
        assertThat(media.avTransportUri()).startsWith("x-rincon-queue");
        assertThat(value(rig.transport.positionInfo(rig.player(1), rig.later())).currentTrackUri()).isNotNull();
        value(rig.transport.play(rig.player(1), rig.later()));
        value(rig.transport.pause(rig.player(1), rig.later()));
        value(rig.transport.next(rig.player(1), rig.later()));
        value(rig.transport.previous(rig.player(1), rig.later()));
        value(rig.transport.setVolume(rig.player(1), 30, rig.later()));
        assertThat(rig.transport.status(rig.player(1)).online()).isTrue();
        assertThat(rig.transport.status(rig.player(2)).online()).isFalse();
        assertThat(rig.speaker(2).requests()).isEmpty();
        assertThat(rig.speaker(1).requests()).hasSize(11);
    }

    @Test
    void aTopologyReadIsNumberedPublishedAndTold() {
        long before = rig.cache.current().orElseThrow().readSeq();
        Topology first = value(rig.transport.readTopology(rig.player(1), rig.later()));
        assertThat(first.readSeq()).isGreaterThan(before);
        assertThat(rig.cache.current()).contains(first);
        assertThat(rig.cache.startRead()).isGreaterThan(first.readSeq());
        assertThat(rig.heard.topologies).hasSize(2);
        assertThat(rig.count("GetZoneGroupState")).isEqualTo(1);
    }

    @Test
    void aTopologyReadThatFailsPublishesNothing() {
        rig.speaker(1).fail("GetZoneGroupState", 500, "");
        Topology held = rig.cache.current().orElseThrow();
        assertThat(rig.transport.readTopology(rig.player(1), rig.later())).isNotInstanceOf(CallResult.Ok.class);
        assertThat(rig.cache.current()).contains(held);
        assertThat(rig.heard.topologies).hasSize(1);
    }

    @Test
    void anOlderReadNeverOverwritesANewerOneWhateverOrderTheyFinishIn() {
        long slow = rig.cache.startRead();
        value(rig.transport.readTopology(rig.player(1), rig.later()));
        Topology newer = rig.cache.current().orElseThrow();
        assertThat(rig.cache.offer(newer.withReadSeq(slow))).isFalse();
        assertThat(rig.cache.current()).contains(newer);
    }

    @Test
    void aCallToAPlayerThatRefusesConnectionsTriggersABackgroundTopologyRead() {
        rig.speaker(1).close();
        CallResult<TransportState> result = rig.transport.transportInfo(rig.player(1), rig.later());
        assertThat(result).isInstanceOf(CallResult.Unreachable.class);
        assertThat(rig.topologyTriggers.get()).isEqualTo(1);
        assertThat(rig.transport.status(rig.player(1)).online()).isFalse();
    }

    @Test
    void aTopologyReadThatCannotConnectDoesNotTriggerAnother() {
        rig.speaker(1).close();
        CallResult<Topology> result = rig.transport.readTopology(rig.player(1), rig.later());
        assertThat(result).isInstanceOf(CallResult.Unreachable.class);
        assertThat(((CallResult.Unreachable<Topology>) result).step()).isEqualTo(Step.READ_TOPOLOGY);
        assertThat(rig.topologyTriggers.get()).isZero();
    }

    @Test
    void favouritesWithNoAnchorAreUnreachable() {
        CallResult<List<Favourite>> result = rig.transport.favourites(rig.later());
        assertThat(result).isEqualTo(new CallResult.Unreachable<List<Favourite>>(Reason.NO_ROUTE, Step.BROWSE));
        assertThat(rig.speaker(1).requests()).isEmpty();
    }

    @Test
    void favouritesAreReadFromTheAnchor() {
        String empty = "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\"/>";
        rig.speaker(2).answer("Browse", SoapAnswers.browseOf(empty, 0, 0));
        rig.anchor = Optional.of(rig.player(2));
        assertThat(value(rig.transport.favourites(rig.later()))).isEmpty();
        assertThat(rig.count("Browse")).isEqualTo(1);
        assertThat(rig.speaker(2).requests()).hasSize(1);
        assertThat(value(rig.transport.favourites(rig.player(2), rig.later()))).isEmpty();
    }

    @Test
    void refreshAsksForAFullReadOfTheService() {
        rig.transport.refresh(rig.player(1), EventService.RENDERING_CONTROL);
        assertThat(rig.refreshes).containsExactly(new LinkKey(rig.player(1), EventService.RENDERING_CONTROL));
    }

    @Test
    void statusHouseholdAndDeviceStatusAreWhatTheLinkSupplies() {
        assertThat(rig.transport.household().playersFound()).isZero();
        assertThat(rig.transport.status().players()).isZero();
    }

    @Test
    void aListenerAddedLaterHearsTheNextChange() {
        LinkRig.Heard later = new LinkRig.Heard();
        rig.transport.addListener(later);
        value(rig.transport.readTopology(rig.player(1), rig.later()));
        assertThat(later.topologies).hasSize(1);
    }

    @Test
    void aSubscribeHeldAtASpeakerDoesNotDelayATopologyRead() throws Exception {
        CountDownLatch gate = rig.speaker(2).gate();
        rig.speaker(2).always(FakeSpeaker.subscribe(GenaClient.path(EventService.AV_TRANSPORT)),
            new Held(gate, new Answer(200, "", Map.of())));
        try (GenaClient gena = new GenaClient(Clock.systemUTC(), TestPatience.NETWORK, 1000)) {
            CompletableFuture<GenaResult> held = CompletableFuture.supplyAsync(() -> gena.subscribe(
                rig.speaker(2).address(), EventService.AV_TRANSPORT, "http://192.0.2.1:3400/notify/a",
                TestPatience.NETWORK));
            rig.speaker(2).awaitRequest();
            Topology read = value(rig.transport.readTopology(rig.player(1), rig.later()));
            assertThat(read).isNotNull();
            assertThat(held.isDone()).isFalse();
            gate.countDown();
            assertThat(held.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)).isNotNull();
        }
    }
}
