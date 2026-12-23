package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import java.util.Set;

import org.gregochr.home.sonos.device.BadReason;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Playing;
import org.gregochr.home.sonos.device.Reason;
import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** What a reload's guards let through, and which failures say the speaker did nothing. */
class ReloadGuardDecisionTest {

    private static final PlayerId ONE = RelayScript.player(1);

    @ParameterizedTest
    @CsvSource({"TIMED_OUT, false", "RESET, false", "REFUSED, true", "DISABLED, true", "UNREACHABLE, true",
        "BAD_ANSWER, false"})
    void onlySomeFailuresMeanTheSpeakerCertainlyDidNothing(String kind, boolean certainly) {
        CallResult.Failure<Void> failure = switch (kind) {
            case "TIMED_OUT" -> new CallResult.TimedOut<>(Step.PLAY, false);
            case "RESET" -> new CallResult.Unreachable<>(Reason.RESET, Step.PLAY);
            case "REFUSED" -> new CallResult.Refused<>(Refusal.OTHER, 800, Step.PLAY);
            case "DISABLED" -> new CallResult.ApiDisabled<>(Step.PLAY);
            case "UNREACHABLE" -> new CallResult.Unreachable<>(Reason.NO_ROUTE, Step.PLAY);
            default -> new CallResult.BadAnswer<>(Step.PLAY, BadReason.CONNECTION_RESET);
        };

        assertThat(DeviceOutcomes.notDelivered(failure)).isEqualTo(certainly);
    }

    private static ReloadSpec spec(ReloadSpec.Move move, ReloadSpec.Target target) {
        return new ReloadSpec(ONE, target, move, () -> true, null, null, result -> { });
    }

    private static ReloadSpec.Target target(Favourite copy) {
        return new ReloadSpec.Target(RelayRig.id(), RelayRig.ALIAS, RelayRig.URI, copy);
    }

    @Test
    void aRoomPlayingTheFavouriteItselfIsNeverStartedAgain() {
        var owed = new ReloadSpec.Move(null, Set.of(TransportState.PLAYING), Set.of(TransportState.PLAYING), true);

        assertThat(ReloadGuard.refusal(spec(owed, target(null)),
            new Playing(TransportState.PLAYING, RelayRig.URI, null))).contains(ReloadSpec.Result.SKIPPED);
    }

    @Test
    void onlyARoomOwedItsMusicCountsAsLoadedWhenItHoldsTheFavouriteItself() {
        var back = ReloadSpec.Move.toStation(Set.of(TransportState.STOPPED), Set.of());

        assertThat(ReloadGuard.refusal(spec(back, target(null)),
            new Playing(TransportState.STOPPED, RelayRig.URI, null))).contains(ReloadSpec.Result.MOVED_ON);
    }

    @Test
    void theKeptCopyServesOnlyAMoveBackAndAListedFavouriteMustStillBeTheSame() {
        var copy = RelayRig.favourites(RelayRig.OTHER_URI).get(0);
        var listed = RelayRig.favourites(RelayRig.URI).get(0);
        var toRelay = spec(ReloadSpec.Move.toRelay("x", Set.of()), target(copy));

        assertThat(ReloadGuard.favourite(toRelay, Optional.of(listed))).containsSame(listed);
        assertThat(ReloadGuard.favourite(toRelay, Optional.of(copy))).isEmpty();
    }

    @Test
    void aPlayingReportBeforeTheCallsAreDoneLeavesTheWindowOpen() {
        try (SonosRig rig = SonosRig.of(1)) {
            ReloadWindows windows = new ReloadWindows(rig.time.ticker());
            windows.begin(Set.of("lounge"));
            windows.stopping("lounge");

            windows.playing("lounge");

            assertThat(windows.stopping("lounge")).isTrue();
        }
    }
}
