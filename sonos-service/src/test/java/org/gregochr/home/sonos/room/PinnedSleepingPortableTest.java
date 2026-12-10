package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.state.GoneState;
import org.gregochr.home.sonos.command.TransportSpec;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.VanishedDevice;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.testing.RecordingReports;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

/** A portable that is asleep when the service starts: 503 if the owner pinned it, 404 until it wakes if not. */
class PinnedSleepingPortableTest {

    @Test
    void aPinnedPortableAsleepAtStartupAnswers503AndAnUnpinnedOneAnswers404() {
        Topology visible = Topologies.of(1, 1);
        Topology asleep = new Topology(visible.players(), visible.groups(), List.of(), List.of(
            new VanishedDevice(FakeIds.player(2), VanishedDevice.SLEEPING_REASON)), 1);
        SonosSettings pinned = TestSettings.pinned(Map.of("move", FakeIds.player(2).hashed()), Map.of());
        try (SonosRig pinnedRig = SonosRig.empty(pinned); SonosRig plainRig = SonosRig.empty()) {
            pinnedRig.sonos.publish(asleep);
            plainRig.sonos.publish(asleep);

            assertThatThrownBy(() -> pinnedRig.commands.transport("move", TransportSpec.Action.PLAY, "rig"))
                .isInstanceOf(CommandRejectedException.class).extracting(
                    e -> ((CommandRejectedException) e).problem().type()).isEqualTo(ProblemType.DEVICE_OFFLINE);
            assertThatThrownBy(() -> plainRig.commands.transport("move", TransportSpec.Action.PLAY, "rig"))
                .isInstanceOf(CommandRejectedException.class).extracting(
                    e -> ((CommandRejectedException) e).problem().type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
        }
    }

    @Test
    void aPinnedSleepingPortableThatWakesKeepsItsKeyTakesItsRealNameAndIsNeverGone() {
        SonosSettings pinned = TestSettings.pinned(Map.of("move", FakeIds.player(2).hashed()), Map.of());
        FakeSonos sonos = new FakeSonos();
        RecordingReports sink = new RecordingReports();
        RoomStates states = new RoomStates(sonos, sink, pinned, StateLock.plain());
        sonos.addListener(states);
        states.start();
        ResourceId move = SonosKinds.room(ResourceKey.of("move"));
        Topology visible = Topologies.of(1, 1);
        sonos.publish(new Topology(visible.players(), visible.groups(), List.of(), List.of(
            new VanishedDevice(FakeIds.player(2), VanishedDevice.SLEEPING_REASON)), 1));
        assertThat(states.catalogue().room(ResourceKey.of("move")).orElseThrow().name()).isEqualTo("move");
        assertThat(states.catalogue().room(ResourceKey.of("move")).orElseThrow().sleeping()).isTrue();
        int occurrences = sink.occurrences().size();

        Topology awake = Topologies.of(2, 1, 2);
        List<Player> players = new ArrayList<>(awake.players());
        Player second = players.get(1);
        players.set(1, new Player(second.id(), "Bedroom Move", second.address(), second.bootSeq()));
        sonos.publish(new Topology(players, awake.groups(), List.of(), List.of(), 2));

        Catalogue.RoomEntry woken = states.catalogue().room(ResourceKey.of("move")).orElseThrow();
        assertThat(woken.name()).isEqualTo("Bedroom Move");
        assertThat(woken.sleeping()).isFalse();
        assertThat(woken.player()).isEqualTo(FakeIds.player(2));
        assertThat(sink.latest().get(move)).isInstanceOf(RoomState.class);
        assertThat(sink.reports()).noneMatch(report -> report.resource().equals(move)
            && report.state() instanceof GoneState);
        assertThat(sink.registered()).containsOnlyOnce(move);
        assertThat(sink.occurrences()).hasSize(occurrences + 1);
    }
}
