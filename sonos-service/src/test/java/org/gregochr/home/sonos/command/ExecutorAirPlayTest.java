package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;

/** A room whose source is AirPlay is sent every command a Sonos source is (4d). */
class ExecutorAirPlayTest {

    private static void playingFromAirPlay(SonosRig rig, int player) {
        rig.sonos.report(player, new PlayerReport(null, "x-sonos-vli:abc:airplay", SourceKind.AIRPLAY, null, null,
            null, TrackState.ABSENT, null, null, null));
    }

    @Test
    void aStreamIsPlayedOnARoomPlayingFromAirPlay() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            playingFromAirPlay(rig, 1);
            var target = StreamUrls.target("http://h.example.com/stream", "Radio One");

            Outcome outcome = rig.run(1, new StreamSpec(target, null, null));

            assertThat(outcome).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(rig.sonos.calls()).containsExactly("playStream(1,Radio One)");
        }
    }

    @Test
    void aRoomPlayingFromAirPlayJoinsAGroup() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            playingFromAirPlay(rig, 1);

            Outcome outcome = rig.run(1, new GroupSpec("room_1", "room_2"));

            assertThat(outcome).isInstanceOf(Outcome.Succeeded.class);
            assertThat(rig.sonos.calls()).contains("join(1,2)");
        }
    }

    @Test
    void aRoomPlayingFromAirPlayLeavesItsGroup() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            playingFromAirPlay(rig, 2);

            Outcome outcome = rig.run(2, new UngroupSpec("room_2"));

            assertThat(outcome).isInstanceOf(Outcome.Succeeded.class);
            assertThat(rig.sonos.calls()).contains("leave(2)");
        }
    }

    @Test
    void aVolumeStepIsAppliedToARoomPlayingFromAirPlay() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            playingFromAirPlay(rig, 1);
            rig.sonos.volumeOf(1, 20);

            Outcome outcome = rig.run(1, new VolumeStepSpec(VolumeStepSpec.Direction.UP, 1, 3, 60));

            assertThat(outcome).isInstanceOf(Outcome.Succeeded.class);
            assertThat(rig.sonos.calls()).contains("setVolume(1,23)");
        }
    }
}
