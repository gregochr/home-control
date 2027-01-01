package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.room.RoomState;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.room.StateLock;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.RecordingReports;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Leaving the topology counts a player's sources lost (ADR-0045), so that a read begun before it left, and answered
 * after it came back, gives values and makes nothing known.
 *
 * <p>The {@code @Timeout} is a hang guard on the whole test, not a wait for anything: every real wait inside is
 * {@link TestPatience}'s, so it is not patience and PIT does not shorten it.
 */
@Timeout(value = 2, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class DepartedPlayerReadTest {

    private final LinkRig rig = new LinkRig(1, 2);
    private final RecordingReports sink = new RecordingReports();

    @AfterEach
    void stop() {
        rig.close();
    }

    @ParameterizedTest
    @CsvSource({"RENDERING_CONTROL,GetVolume,soap/volume.xml,volume",
        "AV_TRANSPORT,GetTransportInfo,soap/transport-info.xml,playback"})
    void aReadBegunBeforeAPlayerLeftMakesNothingKnownOnceItIsBack(EventService service, String action, String answer,
            String member) throws InterruptedException {
        // as the link wires it
        rig.health.onUnusable(rig.sources::silenced);
        RoomStates states = new RoomStates(rig.transport, sink, TestSettings.defaults(), StateLock.plain());
        rig.hub.add(states);
        states.start();
        rig.hub.topologyChanged(rig.cache.current().orElseThrow());
        FullReads reads = new FullReads(rig.transport, rig.hub, rig.applied, rig.told, rig.sources, rig.ticker,
            TestPatience.SOCKET, LinkRig.atOnce(key -> { }));
        LinkKey key = new LinkKey(rig.player(1), service);
        CountDownLatch gate = rig.speaker(1).gate();
        rig.speaker(1).once(action, new FakeSpeaker.Held(gate, new FakeSpeaker.Answer(200, Fixtures.text(answer))));
        Thread read = Thread.ofPlatform().start(() -> reads.read(key));
        Eventually.await("the read to reach the speaker", () -> rig.count(action) == 1);

        topologyNames(2);
        topologyNames(1, 2);
        gate.countDown();
        read.join(TestPatience.NETWORK);
        assertThat(read.isAlive()).isFalse();

        assertThat(unknown()).contains(member);
        reads.read(key);
        assertThat(unknown()).doesNotContain(member);
    }

    /** A new grouping, taken as the link takes one: the players followed, and the listeners told. */
    private void topologyNames(int... numbers) {
        Map<Integer, Integer> ports = Map.of(1, rig.speaker(1).address().getPort(),
            2, rig.speaker(2).address().getPort());
        Topology named = Topologies.of(rig.cache.startRead(), ports, numbers);
        rig.health.follow(named.players().stream().map(Player::id).toList());
        rig.cache.offer(named);
    }

    private List<String> unknown() {
        return ((RoomState) sink.latest().get(SonosKinds.room(ResourceKey.of("room_1")))).unknown().names();
    }
}
