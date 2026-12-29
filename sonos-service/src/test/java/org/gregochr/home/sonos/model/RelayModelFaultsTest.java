package org.gregochr.home.sonos.model;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * The smallest seed that found each fault, under its name. A seed stands for its run only while the generator and the
 * model speaker draw the same numbers: after a change to either, the fault is looked for again and its seed replaced.
 */
class RelayModelFaultsTest {

    private static void holds(long seed) {
        World world = Sim.run(Scenario.of(seed));
        assertThat(world.broken).as("seed %d%n%s", seed, String.join("\n", world.timeline())).isEmpty();
    }

    @Test
    void aPauseRefusedThenAnAppPlayThenARestartLeavesTheMusicPlaying() {
        holds(365);
    }

    @Test
    void anAppPlayAfterAPauseOfAStoppedRoomIsNotStoppedByARestart() {
        holds(2635);
    }

    @Test
    void anAppStopBeforeOurLoadIsSentIsNotUndone() {
        holds(2312);
    }

    @Test
    void aVanishedSpeakerIsGivenTheMusicItIsOwed() {
        holds(301);
    }

    @Test
    void aSpeakerThatConnectsJustBeforeTheSendIsNotLoadedOverItsSound() {
        holds(12);
    }

    @Test
    void aRoomWhoseToggleWasSentAsAPauseThatFailedIsNotMoved() {
        holds(224);
    }

    @Test
    void aRoomWhosePauseTimedOutIsNotMoved() {
        holds(707);
    }

    @Test
    void aRoomWhosePauseWasRefusedAsOfflineIsNotMoved() {
        holds(3887);
    }

    @Test
    void theHandBackAtShutdownDoesNotDropMusicStillOwed() {
        holds(3090);
    }
}
