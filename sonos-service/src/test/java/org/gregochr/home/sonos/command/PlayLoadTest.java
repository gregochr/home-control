package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.GlobalPlayer;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;

/** One play's record when the play comes to no outcome at all: it threw (docs/STEP-12B.md section 3). */
class PlayLoadTest {

    private static final PlayerId ONE = FakeIds.player(1);
    private static final Favourite STATION = GlobalPlayer.station("global_svc_901", "Mine", null);
    private static final Favourite UNTITLED = GlobalPlayer.station("global_svc_901", "", null);

    @Test
    void aPlayThatThrewAfterItsLoadWasNotedKeepsIt() {
        try (SonosRig rig = SonosRig.of(1)) {
            PlayLoad load = new PlayLoad(rig.states, STATION, STATION.uri());
            load.sendingDirect(ONE);

            load.ended(null, false);

            assertThat(rig.states.loads().titled(ONE, UNTITLED).title()).isEqualTo("Mine");
        }
    }

    @Test
    void aPlayThatThrewBeforeAnythingWasNotedNotesNothing() {
        try (SonosRig rig = SonosRig.of(1)) {
            PlayLoad load = new PlayLoad(rig.states, STATION, STATION.uri());

            load.ended(null, false);

            assertThat(rig.states.loads().titled(ONE, UNTITLED)).isSameAs(UNTITLED);
        }
    }
}
