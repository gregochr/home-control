package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import org.gregochr.home.sonos.room.RelayKey;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Which left-over and relayed rooms are given their station, and which of them are started. */
class RelayHandBackDecisionTest {

    private static RelayRoom leftOver(RelayScript script) {
        RelayRoom room = script.room(1);
        room.leftOver = true;
        room.media = script.relay.relayUri();
        room.transport = TransportState.STOPPED;
        return room;
    }

    @ParameterizedTest
    @CsvSource({"PLAYING, false, true", "PLAYING, true, false", "STOPPED, false, false", "PAUSED, false, false"})
    void aStoppedRoomIsStartedOnlyIfItWasPlayingAndNothingHasToldItToBeQuiet(TransportState first, boolean told,
                                                                              boolean started) {
        try (RelayScript script = new RelayScript(1)) {
            leftOver(script).firstTransport = first;
            if (told) {
                Debts.silencing(script.relay.counts, RelayScript.player(1));
            }

            script.handBack.recover();

            assertThat(script.sent).singleElement().satisfies(spec ->
                assertThat(spec.move().playIn().contains(TransportState.STOPPED)
                    && spec.recovery().ask() == Recovery.Answer.START).isEqualTo(started));
        }
    }

    @Test
    void aRoomThatIsNotLeftOverIsNotRecovered() {
        try (RelayScript script = new RelayScript(1)) {
            leftOver(script).leftOver = false;

            script.handBack.recover();

            assertThat(script.sent).isEmpty();
        }
    }

    @ParameterizedTest
    @CsvSource({"SENT, false", "MOVED_ON, false", "OWED, false", "FAILED, true", "SKIPPED, true"})
    void aRoomStopsBeingLeftOverOnlyOnceItWasDealtWith(ReloadSpec.Result result, boolean still) {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = leftOver(script);
            script.answer(result);

            script.handBack.recover();

            assertThat(room.leftOver).isEqualTo(still);
            assertThat(room.recoveries).isEqualTo(1);
        }
    }

    @Test
    void aReloadThatHasToWaitIsNoTry() {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = leftOver(script);
            script.answer(ReloadSpec.Result.WAIT);

            script.handBack.recover();

            assertThat(room.recoveries).isZero();
            assertThat(room.leftOver).isTrue();
        }
    }

    @Test
    void aRampOrAGroupingPressSinceTheStartDoesNotKeepALeftOverRoomStopped() {
        try (RelayScript script = new RelayScript(1)) {
            leftOver(script).firstTransport = TransportState.PLAYING;
            script.relay.counts.accepted(Set.of(RelayScript.player(1)));

            script.handBack.recover();

            assertThat(script.sent).singleElement().satisfies(spec -> {
                assertThat(spec.move().playIn()).contains(TransportState.STOPPED);
                assertThat(spec.recovery().ask()).isEqualTo(Recovery.Answer.START);
            });
        }
    }

    @Test
    void aReloadTheQueueRefusesIsNoTry() {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = leftOver(script);
            script.accepts = false;

            script.handBack.recover();

            assertThat(room.recoveries).isZero();
        }
    }

    @Test
    void shutdownLeavesAloneARoomThatFollowsAnother() {
        try (RelayScript script = new RelayScript(1, 2)) {
            script.room(2).media = script.relay.relayUri();
            script.relay.rig.sonos.publish(Topologies.grouped(2, 1, 2));

            script.handBack.handBack();

            assertThat(script.sent).isEmpty();
        }
    }

    @Test
    void shutdownDoesNotStartARoomForADebtSomeoneHasOvertaken() {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = script.room(1);
            room.media = RelayRig.URI;
            room.owed = Debts.debt(script.relay, RelayKeys.listed(), 0);
            Debts.silencing(script.relay.counts, RelayScript.player(1));

            script.handBack.handBack();

            assertThat(script.sent).isEmpty();
        }
    }

    @Test
    void shutdownSendsEveryRoomThisRunSentToTheRelayThoughNoReportOfItHasCome() {
        try (RelayScript script = new RelayScript(1, 2)) {
            script.room(2).media = RelayRig.URI;
            script.room(2).sending(RelayKeys.listed());
            // Whoever leads now: the send under way may be what makes this room the leader.
            script.relay.rig.sonos.publish(Topologies.grouped(2, 1, 2));

            script.handBack.handBack();

            assertThat(script.sent).singleElement().satisfies(spec -> {
                assertThat(spec.coordinator()).isEqualTo(RelayScript.player(2));
                assertThat(spec.favourite().id()).isEqualTo(RelayRig.id());
            });
        }
    }

    @Test
    void onlyTheLastFewFavouritesSentToARoomAreLookedFor() {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = script.room(1);
            for (String id : new String[] {"a", "b", "c", "a", "d", "e"}) {
                room.sending(named(id));
            }

            assertThat(room.sentToRelay()).containsExactly(named("c"), named("a"), named("d"), named("e"));
        }
    }

    private static RelayKey named(String favouriteId) {
        return new RelayKey(favouriteId, "0000000000000000");
    }
}
