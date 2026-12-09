package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.testing.RecordingSink;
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
     */
    @Test
    void noReaderEverFindsARoomInTheCatalogueBeforeItsState() {
        FakeSonos fake = new FakeSonos();
        RecordingSink own = new RecordingSink();
        List<String> windows = new ArrayList<>();
        AtomicReference<RoomStates> assembler = new AtomicReference<>();
        Runnable check = () -> assembler.get().catalogue().rooms().stream()
            .filter(room -> !own.latest().containsKey(room.resource()))
            .forEach(room -> windows.add(room.resource().path() + " is in the catalogue before its state"));
        DeviceSink checking = new DeviceSink() {
            @Override
            public void register(ResourceId resource) {
                own.register(resource);
                check.run();
            }

            @Override
            public void report(ResourceId resource, Object reported) {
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

        assertThat(windows).isEmpty();
        assertThat(checked.catalogue().rooms()).hasSize(3);
        assertThat(own.latest()).containsKeys(ROOM_1, ROOM_2, SonosKinds.room(ResourceKey.of("room_3")));
    }
}
