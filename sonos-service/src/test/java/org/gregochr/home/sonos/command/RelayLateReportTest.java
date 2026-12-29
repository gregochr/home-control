package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;

/** A speaker whose reports of before a pause arrive after it (docs/STEP-11.md 3.5). */
class RelayLateReportTest {

    @Test
    void theEmptyStopOfBeforeThePlayHeardAfterAPauseThatNeverTookDoesNotEndTheSilence() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.commands.favourite(RelayDebtRulesTest.key(relay, 1), RelayRig.ALIAS, null, "test");
            relay.settle();
            relay.rig.sonos.failNext(Step.PAUSE, 1, new CallResult.TimedOut<>(Step.PAUSE));
            relay.commands.transport(RelayDebtRulesTest.key(relay, 1), TransportSpec.Action.PAUSE, "test");
            relay.settle();

            // Late, in the order the speaker sent them.
            relay.shows(1, TransportState.STOPPED, "");
            relay.shows(1, TransportState.TRANSITIONING, RelayRig.URI);
            relay.shows(1, TransportState.PLAYING, RelayRig.URI);

            assertThat(relay.counts.silent(RelayScript.player(1))).isTrue();
        }
    }

    @Test
    void theFirstWordOfOneBackFromOutOfReachDoesNotUndoAPauseRefusedWhileItWasGone() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.commands.favourite(RelayDebtRulesTest.key(relay, 1), RelayRig.ALIAS, null, "test");
            relay.settle();
            relay.shows(1, TransportState.PLAYING, RelayRig.URI);
            // Still of before the play, late.
            relay.shows(1, TransportState.STOPPED, "");
            RelayOutOfReachRig.offline(relay);
            ThrowingCallable pause = () -> relay.commands.transport(RelayDebtRulesTest.key(relay, 1),
                TransportSpec.Action.PAUSE, "test");
            assertThatThrownBy(pause).isInstanceOf(CommandRejectedException.class);

            RelayOutOfReachRig.online(relay);
            relay.shows(1, TransportState.PLAYING, RelayRig.URI);

            assertThat(relay.counts.silent(RelayScript.player(1))).isTrue();
        }
    }
}
