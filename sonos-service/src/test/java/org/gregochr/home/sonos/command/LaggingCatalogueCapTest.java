package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

/**
 * The link's cache can hold a group member the assembler has not catalogued yet. Its cap is not known, so a group
 * volume must not write it at the global maximum, which may be above its own cap: it is left out, and every other
 * member keeps its own cap.
 */
class LaggingCatalogueCapTest {

    private static final Outcome DONE = new Outcome.Succeeded(false, null);

    @Test
    void aMemberTheCatalogueHasNotSeenYetIsNotWrittenAndTheOthersKeepTheirOwnCaps() throws Exception {
        try (SonosRig rig = SonosRig.grouped(TestSettings.volumes(3, 60, Map.of("room_2", 30)), 1, 2)) {
            // The link's cache moves on (a third speaker joined the group) before the assembler has been told.
            rig.sonos.setTopology(Topologies.grouped(2, 1, 2, 3));

            Outcome outcome = rig.groupVolume(1, 100);

            assertThat(outcome).isEqualTo(DONE);
            assertThat(rig.sonos.calls()).contains("setVolume(1,60)", "setVolume(2,30)")
                .noneMatch(call -> call.startsWith("setVolume(3,"))
                .noneMatch(call -> call.startsWith("refresh(3,"));
        }
    }

    @Test
    void onceTheCatalogueHasSeenTheMemberItIsWrittenUnderItsOwnCap() throws Exception {
        try (SonosRig rig = SonosRig.grouped(TestSettings.volumes(3, 60, Map.of("room_3", 20)), 1, 2)) {
            rig.sonos.publish(Topologies.grouped(2, 1, 2, 3));

            Outcome outcome = rig.groupVolume(1, 100);

            assertThat(outcome).isEqualTo(DONE);
            assertThat(rig.sonos.calls()).contains("setVolume(1,60)", "setVolume(2,60)", "setVolume(3,20)");
        }
    }
}
