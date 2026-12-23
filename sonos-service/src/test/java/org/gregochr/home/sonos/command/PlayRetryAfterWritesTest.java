package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A play that wrote a volume first and is then refused is tried once more where the group is now led. */
class PlayRetryAfterWritesTest {

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void theRetryGoesToTheCoordinatorAFreshReadFindsAndItsAnswerIsTheOutcome(boolean refusedAgain) throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            CallResult.Failure<Void> refused =
                new CallResult.Refused<>(Refusal.NOT_COORDINATOR_OR_UNPLAYABLE, 800, Step.PLAY);
            rig.sonos.failNext(Step.PLAY, 1, refused);
            if (refusedAgain) {
                rig.sonos.failNext(Step.PLAY, 2, refused);
            }
            rig.sonos.onCall(call -> {
                if (call.equals("playFavourite(1)")) {
                    rig.sonos.setTopology(Topologies.grouped(9, 2, 1));
                }
            });

            Outcome outcome = rig.runQueued(2,
                new FavouriteSpec("fav_a", "FV:2/1", null, 30));

            assertThat(rig.sonos.calls()).contains("playFavourite(1)", "playFavourite(2)");
            assertThat(outcome instanceof Outcome.Failed).isEqualTo(refusedAgain);
        }
    }
}
