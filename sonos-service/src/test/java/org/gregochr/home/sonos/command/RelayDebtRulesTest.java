package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** When a room left silent is started, and whose it is after its group has changed (docs/STEP-11.md 3.5). */
class RelayDebtRulesTest {

    private static final CallResult.TimedOut<Void> LOST = new CallResult.TimedOut<>(Step.PLAY);
    static final String QUEUE = "x-rincon-queue:1";
    private static final String BACK = "load(1,own,play)";

    static String key(RelayRig relay, int player) {
        return relay.rig.room(player).path().substring("rooms/".length());
    }

    static RelayRoom room(RelayRig relay, int player) {
        return relay.plays.rooms().of(RelayScript.player(player));
    }

    static void after(RelayRig relay, int seconds) throws Exception {
        relay.advance(Duration.ofSeconds(seconds));
        relay.tick();
    }

    private static void payments(RelayRig relay) throws Exception {
        for (int tick = 0; tick < 3; tick++) {
            after(relay, 60);
        }
    }

    static void ramp(RelayRig relay, int player, boolean thenOff) throws Exception {
        relay.commands.ramp(key(relay, player), Bodies.json("""
            {"rampKey":"r1","curve":"linear","from":20,"to":10,"durationMs":1000,"thenOff":%s}""".formatted(thenOff)),
            "test");
    }

    /** Room 1, grouped with room 2 or not, left stopped and owed after a move to the relay whose Plays failed. */
    static RelayRig owed(boolean grouped) throws Exception {
        RelayRig relay = new RelayRig(SonosRig.ramping(1, 2));
        relay.rig.sonos.publish(grouped ? Topologies.grouped(2, 1, 2)
            : Topologies.groups(2, new int[] {1}, new int[] {2}));
        relay.playsDirectly(1);
        for (int play = 0; play < 3; play++) {
            relay.rig.sonos.failNext(Step.PLAY, 1, LOST);
        }
        relay.tick();
        assertThat(room(relay, 1).owed).isNotNull();
        relay.rig.sonos.clearCalls();
        return relay;
    }

    /** A room just moved to the relay, whose speaker has connected or not, and has reported nothing since. */
    static RelayRig moved(boolean connected, boolean grouped) throws Exception {
        RelayRig relay = new RelayRig(SonosRig.ramping(1, 2));
        relay.rig.sonos.publish(grouped ? Topologies.grouped(2, 1, 2)
            : Topologies.groups(2, new int[] {1}, new int[] {2}));
        relay.onNewStation = station -> station.connected = connected;
        relay.playsDirectly(1);
        relay.tick();
        relay.rig.sonos.clearCalls();
        return relay;
    }

    /** A person presses play on the room again; its music is not seen. */
    private static void pressedAgain(RelayRig relay) throws Exception {
        relay.commands.favourite(key(relay, 1), RelayRig.ALIAS, null, "test");
        relay.settle();
        relay.rig.sonos.clearCalls();
    }

    /** The speaker reports this state of what it is loaded with. */
    static void reports(RelayRig relay, TransportState state) {
        relay.shows(1, state, relay.rig.sonos.mediaNow(1));
    }

    static void report(RelayRig relay, int player, TransportState state, String uri) {
        relay.rig.sonos.report(player, new PlayerReport(state, uri, SourceKind.RADIO, null, null, null,
            TrackState.ABSENT, null, null, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ramp", "ungroup"})
    void aRampOrGroupingPressDoesNotKeepARoomWhoseSpeakerNeverConnectedSilent(String press) throws Exception {
        try (RelayRig relay = moved(false, false)) {
            if ("ramp".equals(press)) {
                ramp(relay, 1, false);
            } else {
                relay.commands.ungroup(key(relay, 1), "test");
            }
            relay.settle();
            relay.rig.sonos.clearCalls();
            reports(relay, TransportState.STOPPED);

            after(relay, 5);

            assertThat(relay.loads()).contains(BACK);
            assertThat(relay.rig.sonos.transportNow(1)).isEqualTo(TransportState.PLAYING);
        }
    }

    @Test
    void aRoomFoundPlayingByReadingIsNotStartedWhenItIsStoppedLater() throws Exception {
        try (RelayRig relay = moved(true, false)) {
            // Playing, though no event has said so: the reload at 10 s reads the speaker and finds it.
            relay.rig.sonos.transportOf(1, TransportState.PLAYING);
            report(relay, 1, TransportState.TRANSITIONING, relay.rig.sonos.mediaNow(1));
            after(relay, 10);
            reports(relay, TransportState.STOPPED);

            after(relay, 5);
            after(relay, 60);

            assertThat(relay.loads()).isEmpty();
        }
    }

    @Test
    void aDebtFoundPlayingByReadingIsPaidAndALaterStopIsNotUndone() throws Exception {
        try (RelayRig relay = owed(false)) {
            relay.rig.sonos.transportOf(1, TransportState.PLAYING);
            after(relay, 60);
            assertThat(room(relay, 1).owed).isNull();
            relay.rig.sonos.transportOf(1, TransportState.STOPPED);

            payments(relay);

            assertThat(relay.loads()).isEmpty();
        }
    }

    @Test
    void aFadeThatEndsInAPauseEndsADebtOnceItsPauseHasGoneOut() throws Exception {
        try (RelayRig relay = owed(false)) {
            ramp(relay, 1, true);
            relay.settle();
            relay.advance(Duration.ofSeconds(2));
            relay.settle();
            relay.rig.sonos.clearCalls();

            payments(relay);

            assertThat(relay.loads()).isEmpty();
            assertThat(room(relay, 1).owed).isNull();
        }
    }

    @Test
    void aCommandToAMemberIsToldToTheWholeGroupSoItEndsTheDebt() throws Exception {
        try (RelayRig relay = owed(true)) {
            relay.commands.transport(key(relay, 2), TransportSpec.Action.PAUSE, "test");
            relay.settle();
            relay.rig.sonos.clearCalls();

            payments(relay);

            assertThat(relay.loads()).isEmpty();
        }
    }

    @Test
    void aRoomToldSomethingBeforeItJoinedBlocksNothing() throws Exception {
        try (RelayRig relay = owed(false)) {
            relay.commands.transport(key(relay, 2), TransportSpec.Action.PAUSE, "test");
            relay.settle();
            relay.rig.sonos.publish(Topologies.grouped(60, 1, 2));
            relay.rig.sonos.clearCalls();

            payments(relay);

            assertThat(relay.loads()).containsExactly(BACK);
        }
    }

    static Stream<Arguments> orders() {
        List<Arguments> orders = new ArrayList<>();
        for (String order : List.of("GAS", "GSA", "AGS", "ASG", "SGA", "SAG")) {
            orders.add(Arguments.of(order, "a debt"));
            orders.add(Arguments.of(order, "a check"));
        }
        return orders.stream();
    }

    /** G: room 1 leaves and room 2 takes the stream over; A: their addresses are reported; S: room 2 STOPPED. */
    @ParameterizedTest
    @MethodSource("orders")
    void theNewCoordinatorIsStartedWhateverOrderTheReportsComeIn(String order, String what) throws Exception {
        try (RelayRig relay = "a debt".equals(what) ? owed(true) : moved(true, true)) {
            String held = relay.rig.sonos.mediaNow(1);
            // The speakers as they are from now, which a direct read finds.
            relay.rig.sonos.loadedOf(2, held, null);
            relay.rig.sonos.transportOf(2, TransportState.STOPPED);
            relay.rig.sonos.loadedOf(1, QUEUE, null);
            relay.rig.sonos.transportOf(1, TransportState.STOPPED);
            for (char step : order.toCharArray()) {
                if (step == 'G') {
                    relay.rig.sonos.publish(Topologies.groups(60, new int[] {2}, new int[] {1}));
                } else if (step == 'A') {
                    report(relay, 2, null, held);
                    report(relay, 1, TransportState.STOPPED, QUEUE);
                } else {
                    report(relay, 2, TransportState.STOPPED, null);
                }
                after(relay, 1);
            }

            payments(relay);

            assertThat(relay.loads().stream().filter(load -> load.startsWith("load(1,own"))).isEmpty();
            assertThat(relay.loads()).containsOnlyOnce("load(2,own,play)");
            assertThat(relay.rig.sonos.transportNow(2)).isEqualTo(TransportState.PLAYING);
        }
    }

    static Stream<Arguments> leavers() {
        return Stream.of(Arguments.of("something else", TransportState.PLAYING),
            Arguments.of("something else", TransportState.STOPPED),
            Arguments.of("the same station", TransportState.PLAYING),
            Arguments.of("the same station", TransportState.STOPPED));
    }

    @ParameterizedTest
    @MethodSource("leavers")
    void aMemberThatLeavesDecidesNothingAndIsLeftAlone(String holds, TransportState state) throws Exception {
        try (RelayRig relay = owed(true)) {
            String uri = "the same station".equals(holds) ? relay.rig.sonos.mediaNow(1) : QUEUE;
            relay.rig.sonos.publish(Topologies.groups(60, new int[] {1}, new int[] {2}));
            relay.shows(2, state, uri);
            relay.rig.sonos.clearCalls();

            payments(relay);

            assertThat(relay.loads()).containsExactly(BACK);
        }
    }

    @Test
    void aDebtEndsTenMinutesAfterItWasMadeHoweverLongTheRoomWasOffline() throws Exception {
        try (RelayRig relay = owed(false)) {
            relay.rig.sonos.statusOf(1, false, false);
            relay.rig.sonos.publish(Topologies.groups(80, new int[] {1}, new int[] {2}));
            for (int minute = 0; minute < 11; minute++) {
                // Not settled: an offline room takes no command, the marker's included.
                relay.advance(Duration.ofSeconds(60));
                relay.supervisor.tick();
            }
            relay.rig.sonos.statusOf(1, true, false);
            // The speaker is found again, which the household's next reading says.
            relay.rig.sonos.publish(Topologies.groups(90, new int[] {1}, new int[] {2}));

            payments(relay);

            assertThat(relay.loads()).doesNotContain(BACK);
            assertThat(room(relay, 1).owed).isNull();
        }
    }

    @Test
    void aRoomBackWithinTenMinutesIsStillStarted() throws Exception {
        try (RelayRig relay = owed(false)) {
            relay.rig.sonos.statusOf(1, false, false);
            relay.rig.sonos.publish(Topologies.groups(80, new int[] {1}, new int[] {2}));
            for (int minute = 0; minute < 5; minute++) {
                // Not settled: an offline room takes no command, the marker's included.
                relay.advance(Duration.ofSeconds(60));
                relay.supervisor.tick();
            }
            relay.rig.sonos.statusOf(1, true, false);
            // The speaker is found again, which the household's next reading says.
            relay.rig.sonos.publish(Topologies.groups(90, new int[] {1}, new int[] {2}));

            payments(relay);

            assertThat(relay.loads()).containsExactly(BACK);
        }
    }

    @Test
    void whatIsReportedWhileTheLoadIsOutCountsAsHeard() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.playsDirectly(1);
            AtomicBoolean done = new AtomicBoolean();
            relay.rig.sonos.onCall(call -> {
                if (call.startsWith("load(1,relay") && done.compareAndSet(false, true)) {
                    report(relay, 1, TransportState.PLAYING, relay.relayUri());
                }
            });
            relay.tick();
            relay.rig.sonos.clearCalls();
            reports(relay, TransportState.STOPPED);

            after(relay, 5);

            assertThat(relay.loads()).isEmpty();
        }
    }

    /** Reports of every kind a silent speaker makes, a tick each, over the minutes after. */
    static void reportsAndTicks(RelayRig relay, int player) throws Exception {
        for (TransportState state : List.of(TransportState.STOPPED, TransportState.PAUSED, TransportState.STOPPED)) {
            relay.shows(player, state, relay.rig.sonos.mediaNow(player));
            after(relay, 60);
        }
        after(relay, 600);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aStopReportedWithinHalfAMinuteIsStartedOnceEvenIfActedOnLater(boolean connected) throws Exception {
        try (RelayRig relay = moved(connected, false)) {
            pressedAgain(relay);
            relay.advance(Duration.ofSeconds(29));
            reports(relay, TransportState.STOPPED);
            relay.advance(Duration.ofSeconds(3));

            relay.tick();

            assertThat(relay.loads()).containsExactly(BACK);
            assertThat(relay.rig.sonos.transportNow(1)).isEqualTo(TransportState.PLAYING);
            relay.shows(1, TransportState.STOPPED, relay.rig.sonos.mediaNow(1));
            relay.rig.sonos.clearCalls();
            reportsAndTicks(relay, 1);
            assertThat(relay.loads()).doesNotContain(BACK);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aStopFirstReportedAfterHalfAMinuteIsNeverUndone(boolean connected) throws Exception {
        try (RelayRig relay = moved(connected, false)) {
            reports(relay, TransportState.TRANSITIONING);
            relay.advance(Duration.ofSeconds(31));
            reports(relay, TransportState.STOPPED);

            relay.tick();
            reportsAndTicks(relay, 1);

            // A move has no half minute: one that never connected, its check still open, is our failed move.
            if (connected) {
                assertThat(relay.loads()).doesNotContain(BACK);
                assertThat(relay.rig.sonos.transportNow(1)).isEqualTo(TransportState.STOPPED);
            } else {
                assertThat(relay.loads()).containsOnlyOnce(BACK);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"PLAYING", "PAUSED"})
    void onceItHasBeenSeenPlayingOrPausedAStopIsNeverUndone(String seen) throws Exception {
        try (RelayRig relay = moved(true, false)) {
            reports(relay, TransportState.valueOf(seen));
            reports(relay, TransportState.STOPPED);

            after(relay, 5);
            reportsAndTicks(relay, 1);

            assertThat(relay.loads()).doesNotContain(BACK);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {29, 31})
    void aCheckThatBecameADebtKeepsTheRuleForAFirstStop(int seconds) throws Exception {
        try (RelayRig relay = moved(true, true)) {
            pressedAgain(relay);
            String held = relay.rig.sonos.mediaNow(1);
            relay.rig.sonos.publish(Topologies.groups(60, new int[] {2}, new int[] {1}));
            relay.rig.sonos.loadedOf(2, held, null);
            relay.rig.sonos.transportOf(2, TransportState.STOPPED);
            report(relay, 2, null, held);
            relay.shows(1, TransportState.STOPPED, QUEUE);
            after(relay, 1);
            report(relay, 2, TransportState.TRANSITIONING, null);
            relay.advance(Duration.ofSeconds(seconds - 1L));
            report(relay, 2, TransportState.STOPPED, null);

            payments(relay);

            assertThat(relay.loads().contains("load(2,own,play)")).isEqualTo(seconds == 29);
        }
    }

    @Test
    void aRampDoesNotGiveADebtItsTriesBack() {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = script.relay.plays.rooms().of(RelayScript.player(1));
            Debts.owe(script.relay, RelayScript.player(1), RelayKeys.listed());
            room.swapOwed(room.owed, room.owed.tried());

            Debts.owe(script.relay, RelayScript.player(1), RelayKeys.listed());

            assertThat(room.owed.tries()).isEqualTo(1);
        }
    }

    @Test
    void shutdownStartsARoomStoppedOnAStationItWasNeverHeardOn() throws Exception {
        try (RelayRig relay = moved(false, false)) {
            reports(relay, TransportState.STOPPED);

            relay.supervisor.giveBack(Duration.ofSeconds(2));
            relay.settle();

            assertThat(relay.loads()).containsExactly(BACK);
            assertThat(relay.rig.sonos.transportNow(1)).isEqualTo(TransportState.PLAYING);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"seen playing", "stopped too late", "paused from the deck",
        "not stopped", "a debt too old", "a debt told what to play"})
    void shutdownStartsNothingThatMayNoLongerBeStarted(String why) throws Exception {
        try (RelayRig relay = why.startsWith("a debt") ? owed(false) : moved(true, false)) {
            if ("seen playing".equals(why)) {
                reports(relay, TransportState.PLAYING);
                reports(relay, TransportState.STOPPED);
            } else if ("stopped too late".equals(why)) {
                reports(relay, TransportState.TRANSITIONING);
                relay.advance(Duration.ofSeconds(31));
                reports(relay, TransportState.STOPPED);
            } else if (why.endsWith("deck") || why.endsWith("to play")) {
                relay.commands.transport(key(relay, 1), TransportSpec.Action.PAUSE, "test");
                relay.settle();
                reports(relay, TransportState.STOPPED);
            } else if ("a debt too old".equals(why)) {
                relay.advance(Duration.ofMinutes(10));
            }
            relay.rig.sonos.clearCalls();

            relay.supervisor.giveBack(Duration.ofSeconds(2));
            relay.settle();

            // A room still playing is handed back, once, as any on the relay is.
            assertThat(relay.loads().stream().filter(load -> load.endsWith(",play)")))
                .hasSize("not stopped".equals(why) ? 1 : 0);
        }
    }
}
