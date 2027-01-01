package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.OptionalLong;

import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.sonos.command.RadioEvidence.Heard;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.TransportState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** What a group's reports say of a time: whether it heard a cut, and whether it stopped unexplained. */
class RadioEvidenceTest {

    private static final PlayerId GROUP = new PlayerId("RINCON_00000000000101400");

    private final ManualTicker ticker = new ManualTicker();
    private final RadioEvidence evidence = new RadioEvidence(ticker);

    /** A second on, and then the group says this. */
    private void says(TransportState state) {
        ticker.advance(Duration.ofSeconds(1));
        evidence.transport(GROUP, state);
    }

    private long later() {
        ticker.advance(Duration.ofSeconds(1));
        return ticker.getAsLong();
    }

    private Heard since(long from) {
        return evidence.heard(GROUP, from, later());
    }

    @Test
    void aGroupThatPlaysAllAlongDidNotHearIt() {
        says(TransportState.PLAYING);
        long from = later();
        says(TransportState.PLAYING);

        assertThat(since(from)).isEqualTo(Heard.NO);
    }

    @ParameterizedTest
    @EnumSource(value = TransportState.class, names = {"TRANSITIONING", "STOPPED", "NO_MEDIA"})
    void aGroupThatLeavesPlayingHeardIt(TransportState state) {
        says(TransportState.PLAYING);
        long from = later();
        says(state);
        says(TransportState.PLAYING);

        assertThat(since(from)).isEqualTo(Heard.YES);
    }

    @Test
    void aDepartureAfterACommandSaysNothingButOneBeforeItDoes() {
        says(TransportState.PLAYING);
        long from = later();
        later();
        evidence.commanded(GROUP);
        says(TransportState.TRANSITIONING);
        assertThat(since(from)).isEqualTo(Heard.CANNOT_TELL);

        says(TransportState.PLAYING);
        long again = later();
        says(TransportState.TRANSITIONING);
        later();
        evidence.commanded(GROUP);
        assertThat(since(again)).isEqualTo(Heard.YES);
    }

    @Test
    void aCommandThatChangesNothingLeavesItPlayingAllAlong() {
        says(TransportState.PLAYING);
        long from = later();
        later();
        evidence.commanded(GROUP);

        assertThat(since(from)).isEqualTo(Heard.NO);
    }

    @Test
    void aPauseOrALostReportSaysNothing() {
        says(TransportState.PLAYING);
        long paused = later();
        says(TransportState.PAUSED);
        assertThat(since(paused)).isEqualTo(Heard.CANNOT_TELL);

        says(TransportState.PLAYING);
        long lost = later();
        later();
        evidence.lost(GROUP);
        assertThat(since(lost)).isEqualTo(Heard.CANNOT_TELL);
    }

    @Test
    void aGroupNeverHeardOfOrNotPlayingWhenItBeganSaysNothing() {
        assertThat(since(ticker.getAsLong())).isEqualTo(Heard.CANNOT_TELL);

        says(TransportState.TRANSITIONING);
        long from = later();

        assertThat(since(from)).isEqualTo(Heard.CANNOT_TELL);
        says(TransportState.TRANSITIONING);
        long again = later();
        says(TransportState.STOPPED);
        assertThat(since(again)).isEqualTo(Heard.CANNOT_TELL);
    }

    @Test
    void aGroupTheRecoveryMovedOffHeardItWhateverItSaid() {
        says(TransportState.PLAYING);
        long from = later();
        later();
        evidence.commanded(GROUP);
        later();
        evidence.movedOff(GROUP);

        assertThat(since(from)).isEqualTo(Heard.YES);
    }

    @Test
    void whatIsSaidAfterTheTimeIsNotOfIt() {
        says(TransportState.PLAYING);
        long from = later();
        long to = later();
        says(TransportState.STOPPED);
        later();
        evidence.movedOff(GROUP);

        assertThat(evidence.heard(GROUP, from, to)).isEqualTo(Heard.NO);
    }

    @Test
    void onlySoManyNotesAreKeptAndAnOlderTimeIsThenNotKnown() {
        says(TransportState.PLAYING);
        long from = later();
        for (int count = 1; count < RadioEvidence.KEPT; count++) {
            says(TransportState.PLAYING);
        }
        assertThat(since(from)).isEqualTo(Heard.NO);

        says(TransportState.PLAYING);

        assertThat(since(from)).isEqualTo(Heard.CANNOT_TELL);
    }

    @Test
    void aPlayerThatLeavesTheHouseholdLeavesNoNotes() {
        says(TransportState.PLAYING);
        long from = later();
        evidence.retain(List.of(GROUP));
        assertThat(since(from)).isEqualTo(Heard.NO);

        evidence.retain(List.of(new PlayerId("RINCON_00000000000201400")));

        assertThat(since(from)).isEqualTo(Heard.CANNOT_TELL);
    }

    @Test
    void aStopWithNothingToExplainItIsGivenWithItsTime() {
        says(TransportState.PLAYING);
        long from = later();
        says(TransportState.TRANSITIONING);
        says(TransportState.STOPPED);
        long stopped = ticker.getAsLong();
        says(TransportState.STOPPED);

        assertThat(evidence.stopped(GROUP, from, later())).isEqualTo(OptionalLong.of(stopped));
        // Once stopped, staying so is no new stop.
        assertThat(evidence.stopped(GROUP, stopped, later())).isEmpty();
    }

    @Test
    void aStopOutsideTheTimeIsNotGiven() {
        says(TransportState.PLAYING);
        long from = later();
        long to = later();
        says(TransportState.STOPPED);

        assertThat(evidence.stopped(GROUP, from, to)).isEmpty();
    }

    @Test
    void aStopAfterACommandAPauseOrAMoveIsExplainedUntilItPlaysAgain() {
        says(TransportState.PLAYING);
        long from = later();
        later();
        evidence.commanded(GROUP);
        says(TransportState.STOPPED);
        says(TransportState.PLAYING);
        says(TransportState.PAUSED);
        says(TransportState.STOPPED);
        says(TransportState.PLAYING);
        later();
        evidence.movedOff(GROUP);
        says(TransportState.STOPPED);
        assertThat(evidence.stopped(GROUP, from, later())).isEmpty();

        says(TransportState.PLAYING);
        says(TransportState.STOPPED);
        long stopped = ticker.getAsLong();

        assertThat(evidence.stopped(GROUP, from, later())).isEqualTo(OptionalLong.of(stopped));
    }
    @Test
    void whatIsSaidAtTheVeryStartOfTheTimeIsWhatItBeganWith() {
        says(TransportState.PLAYING);
        long from = ticker.getAsLong();

        assertThat(since(from)).isEqualTo(Heard.NO);
    }

    @Test
    void aCommandOrAMoveBeforeTheTimeDoesNotHideThatTheGroupWasPlaying() {
        says(TransportState.PLAYING);
        later();
        evidence.commanded(GROUP);
        assertThat(since(later())).isEqualTo(Heard.NO);

        later();
        evidence.movedOff(GROUP);

        assertThat(since(later())).isEqualTo(Heard.NO);
    }
    @Test
    void aStopSaidAgainIsNoNewStopHoweverMuchLater() {
        says(TransportState.PLAYING);
        says(TransportState.STOPPED);
        long from = later();
        says(TransportState.STOPPED);

        assertThat(evidence.stopped(GROUP, from, later())).isEmpty();
    }
}
