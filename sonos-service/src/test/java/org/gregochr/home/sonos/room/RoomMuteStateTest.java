package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.platform.core.state.ResourceState;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.upnp.LastChangeParser;
import org.gregochr.home.sonos.upnp.TransportStates;
import org.junit.jupiter.api.Test;

/** A mute that a speaker reports reaches that room's state, keeps the rest of it, and touches no other room. */
class RoomMuteStateTest {

    private static RoomState reported(SonosRig rig, int number) {
        return (RoomState) rig.store.get(rig.room(number)).reported();
    }

    @Test
    void aRenderingControlEventCarryingOnlyTheMuteFlipsMutedAndKeepsTheVolume() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.report(1, Bodies.volume(33));
            PlayerReport event = new LastChangeParser(new TransportStates())
                .parse(Fixtures.text("lastchange/rendering-mute.xml"));

            rig.sonos.report(1, event);

            assertThat(reported(rig, 1).muted()).isTrue();
            assertThat(reported(rig, 1).volume()).isEqualTo(33);
        }
    }

    @Test
    void aLaterUnmuteReportReplacesTheMuteAndALaterVolumeReportKeepsIt() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.report(1, Bodies.muted(true));
            rig.sonos.report(1, Bodies.volume(10));
            assertThat(reported(rig, 1).muted()).isTrue();

            rig.sonos.report(1, Bodies.muted(false));

            assertThat(reported(rig, 1).muted()).isFalse();
            assertThat(reported(rig, 1).volume()).isEqualTo(10);
        }
    }

    @Test
    void aGroupMembersMuteChangesOnlyItsOwnRoomsStateAndPublishesOneChange() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            rig.sonos.report(1, Bodies.muted(false));
            rig.sonos.report(2, Bodies.muted(false));
            ResourceState coordinatorBefore = rig.store.get(rig.room(1));
            long before = rig.store.seq();

            rig.sonos.report(2, Bodies.muted(true));

            assertThat(reported(rig, 2).muted()).isTrue();
            assertThat(reported(rig, 1).muted()).isFalse();
            assertThat(rig.store.get(rig.room(1))).isEqualTo(coordinatorBefore);
            assertThat(rig.store.seq()).isEqualTo(before + 1);
        }
    }

    @Test
    void theSameMuteReportedAgainPublishesNothing() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.report(1, Bodies.muted(true));
            long before = rig.store.seq();

            rig.sonos.report(1, Bodies.muted(true));

            assertThat(rig.store.seq()).isEqualTo(before);
        }
    }
}
