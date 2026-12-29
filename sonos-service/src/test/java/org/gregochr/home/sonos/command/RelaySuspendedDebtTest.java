package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.gregochr.home.sonos.command.RelayOutOfReachRig.BACK;
import static org.gregochr.home.sonos.command.RelayOutOfReachRig.anHourOn;
import static org.gregochr.home.sonos.command.RelayOutOfReachRig.back;
import static org.gregochr.home.sonos.command.RelayOutOfReachRig.ends;
import static org.gregochr.home.sonos.command.RelayOutOfReachRig.givenBack;
import static org.gregochr.home.sonos.command.RelayOutOfReachRig.later;
import static org.gregochr.home.sonos.command.RelayOutOfReachRig.offline;

import java.util.List;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.EndReason;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Presses refused while a speaker is out of reach: the last one decides, and a silence that never reached it only holds
 * back what it is owed (docs/STEP-11.md 3.5).
 */
class RelaySuspendedDebtTest {

    private static void refused(ThrowingCallable press) {
        assertThatThrownBy(press).isInstanceOf(CommandRejectedException.class);
    }

    private static void press(RelayRig relay, String what) {
        var key = RelayDebtRulesTest.key(relay, 1);
        switch (what) {
            case "pause" -> refused(() -> relay.commands.transport(key, TransportSpec.Action.PAUSE, "test"));
            case "play" -> refused(() -> relay.commands.transport(key, TransportSpec.Action.PLAY, "test"));
            case "other favourite" -> refused(() -> relay.commands.favourite(key, "radio_two", null, "test"));
            default -> throw new IllegalArgumentException(what);
        }
    }

    @ParameterizedTest
    @CsvSource({
        "pause play, true",
        "play pause, false",
        "pause play pause, false",
        "pause other favourite, true",
    })
    void theLastPressDecidesAndWhatComesBackIsWhatWasPlaying(String presses, boolean music) throws Exception {
        try (RelayRig relay = anHourOn()) {
            offline(relay);
            ends(relay, EndReason.WRITE_STUCK);
            for (String what : presses.split(" (?!favourite)")) {
                press(relay, what);
            }
            later(relay, 180);

            back(relay, TransportState.STOPPED);
            later(relay, 30);

            assertThat(givenBack(relay)).isEqualTo(music ? List.of(BACK) : List.of());
        }
    }

    @Test
    void onceItHasBeenHeardWithSilenceStillTheLastWordNothingBringsTheDebtBack() throws Exception {
        try (RelayRig relay = anHourOn()) {
            offline(relay);
            ends(relay, EndReason.WRITE_STUCK);
            press(relay, "pause");
            later(relay, 60);
            back(relay, TransportState.STOPPED);
            later(relay, 30);

            relay.commands.transport(RelayDebtRulesTest.key(relay, 1), TransportSpec.Action.PLAY, "test");
            relay.settle();
            later(relay, 30);

            // The press's own Play is no load; nothing else is sent to give the room back what it had.
            assertThat(givenBack(relay)).isEmpty();
        }
    }
}
