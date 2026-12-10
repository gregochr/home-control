package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.state.ReportsOnline;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.state.GoneState;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.testing.RecordingReports;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

/** The order in which the assembler makes a new room's state and the catalogue that names it visible. */
class RoomStatesPublishOrderTest {

    private static final ResourceId ROOM_1 = SonosKinds.room(ResourceKey.of("room_1"));
    private static final ResourceId ROOM_2 = SonosKinds.room(ResourceKey.of("room_2"));

    /**
     * The seam: the sink looks at the catalogue every reader sees after each call the assembler makes to it, which
     * is every point at which the assembler can be between publishing a room's state and publishing the catalogue.
     * Every room the catalogue lists must already have a state that is not gone, for additions, removals and
     * renames alike.
     */
    @Test
    void noReaderEverFindsARoomInTheCatalogueBeforeItsState() {
        FakeSonos fake = new FakeSonos();
        RecordingReports own = new RecordingReports();
        List<String> windows = new ArrayList<>();
        AtomicReference<RoomStates> assembler = new AtomicReference<>();
        Runnable check = () -> assembler.get().catalogue().rooms().stream()
            .filter(room -> !(own.latest().get(room.resource()) instanceof RoomState))
            .forEach(room -> windows.add(room.resource().path() + " is in the catalogue without a live state"));
        DeviceReports checking = new DeviceReports() {
            @Override
            public void register(ResourceId resource) {
                own.register(resource);
                check.run();
            }

            @Override
            public void report(ResourceId resource, ReportsOnline reported) {
                own.report(resource, reported);
                check.run();
            }

            @Override
            public void occurrence(ResourceId resource, Object data) {
                own.occurrence(resource, data);
                check.run();
            }
        };
        RoomStates checked = new RoomStates(fake, checking, TestSettings.defaults(), StateLock.plain());
        assembler.set(checked);
        fake.addListener(checked);
        checked.start();

        fake.publish(Topologies.of(1, 1));
        fake.publish(Topologies.of(2, 1, 2));
        fake.publish(Topologies.of(3, 1, 2, 3));
        // A removal: room_2 leaves while room_3 stays.
        fake.publish(Topologies.of(4, 1, 3));
        assertThat(own.latest().get(ROOM_2)).isInstanceOf(GoneState.class);
        // A rename: room_1's player is now called Cooking, so its old key goes and a new one appears.
        Topology base = Topologies.of(4, 1, 3);
        List<Player> players = new ArrayList<>(base.players());
        Player first = players.get(0);
        players.set(0, new Player(first.id(), "Cooking", first.address(), first.bootSeq()));
        fake.publish(new Topology(players, base.groups(), List.of(), List.of(), 5));

        assertThat(windows).isEmpty();
        assertThat(own.latest().get(ROOM_1)).isInstanceOf(GoneState.class);
        assertThat(own.latest().get(SonosKinds.room(ResourceKey.of("cooking")))).isInstanceOf(RoomState.class);
        assertThat(checked.catalogue().rooms()).hasSize(2);
    }
}
