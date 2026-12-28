package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.Gate;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;

/** How often a room is tried, who is moved, and which thread waits (docs/STEP-11.md 3.2 and 3.5). */
class RelayPaceTest {

    /** A room whose reload is skipped every time: the events say playing, the speaker says paused. */
    private static RelayRig skipping() throws Exception {
        RelayRig relay = new RelayRig(SonosRig.of(1));
        relay.moved(1);
        relay.rig.sonos.transportOf(1, TransportState.PAUSED);
        relay.stations.get(0).silence = Duration.ofSeconds(10);
        return relay;
    }

    private static int reloadsSince(RelayRig relay, int before) {
        return relay.reloads().size() - before;
    }

    @Test
    void aSkippedReloadBacksOffFiveTenTwentyFortyAndThenEverySixtySeconds() throws Exception {
        try (RelayRig relay = skipping()) {
            int before = relay.reloads().size();
            relay.tick();
            int tries = 1;
            for (int seconds : new int[] {5, 10, 20, 40, 60, 60}) {
                relay.advance(Duration.ofSeconds(seconds).minusNanos(1));
                relay.tick();
                assertThat(reloadsSince(relay, before)).isEqualTo(tries);
                relay.advance(Duration.ofNanos(1));
                relay.tick();
                tries++;
                assertThat(reloadsSince(relay, before)).isEqualTo(tries);
            }
        }
    }

    @Test
    void aNewCommandEndsTheWait() throws Exception {
        try (RelayRig relay = skipping()) {
            int before = relay.reloads().size();
            relay.tick();
            relay.tick();
            assertThat(reloadsSince(relay, before)).isEqualTo(1);

            // Counted against a claim, as a ramp or a grouping press is, and says nothing of what is to play.
            relay.counts.accepted(java.util.Set.of(RelayScript.player(1)));
            relay.tick();

            assertThat(reloadsSince(relay, before)).isEqualTo(2);
        }
    }

    @Test
    void everyRoomPlayingTheFavouriteByOurCommandIsMovedWhenItsStationIsJudged() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1, 2))) {
            relay.playsDirectly(1);
            relay.playsDirectly(2);

            relay.tick();

            assertThat(relay.loads()).containsExactlyInAnyOrder("load(1,relay,play)", "load(2,relay,play)");
        }
    }

    @Test
    void theLearningReadIsNeverMadeOnTheTickAndOnlyOneRunsForACoordinator() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.judgeAtOnce = false;
            relay.playsDirectly(1);
            relay.rig.sonos.clearCalls();

            relay.tick();
            relay.advance(Duration.ofSeconds(31));
            relay.tick();

            assertThat(relay.rig.sonos.calls()).doesNotContain("playing(1)");
            assertThat(relay.judges).hasSize(1);
            relay.releaseJudges();
            assertThat(relay.rig.sonos.calls()).contains("playing(1)");
        }
    }

    @Test
    void theWaitForAudioBeforeAMoveIsNeverMadeOnTheTick() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.duringVerdict(() -> relay.judgeAtOnce = false);
            relay.playsDirectly(1);

            relay.tick();

            assertThat(relay.stations.get(0).audioPatience()).isNull();
            relay.releaseJudges();
            assertThat(relay.stations.get(0).audioPatience()).isEqualTo(Duration.ofSeconds(2));
        }
    }

    @Test
    void shutdownQueuesTheHandBackAndDoesNotWaitForItToRun() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.moved(1);
            relay.rig.sonos.clearCalls();
            Gate browse = relay.rig.sonos.hold(Step.BROWSE, 1);

            relay.supervisor.giveBack(Duration.ofSeconds(2));

            browse.awaitEntered();
            assertThat(relay.loads()).isEmpty();
            browse.release();
            relay.settle();
            assertThat(relay.loads()).containsExactly("load(1,own,play)");
        }
    }
}
