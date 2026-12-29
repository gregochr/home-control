package org.gregochr.home.sonos.model;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * A seed for each known fault, under its name: each was seen to fail on a build that has the fault (the fix reverted,
 * or the same fault put back by hand) and passes without it. A seed stands for its run only while the generator and
 * the model speaker draw the same numbers: after a change to either, the fault is looked for again and its seed
 * replaced.
 */
class RelayModelFaultsTest {

    private static void holds(long seed) {
        World world = Sim.run(Scenario.of(seed));
        assertThat(world.broken).as("seed %d%n%s", seed, String.join("\n", world.timeline())).isEmpty();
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
    void aSilenceThatNeverReachedTheSpeakerDoesNotEndWhatIsOwed() {
        holds(3664);
    }

    @Test
    void aPauseThatTookIsNotReadAsAnEarlierPlay() {
        holds(871);
    }

    @Test
    void aWishForAVanishedRoomIsNotForgotten() {
        holds(61);
    }

    @Test
    void aStopBeforeTheStationLoadIsNotUndone() {
        holds(724);
    }

    @Test
    void aLoadThatNeverArrivedLeavesTheAddressThereWas() {
        holds(441);
    }
}
