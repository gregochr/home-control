package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.key;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.reports;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.Gate;
import org.gregochr.home.sonos.testing.Marker;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The table of docs/STEP-11.md 3.5, walked: for every pair of intents, and however the second one's command ends, the
 * last intent decides.
 */
class RelayIntentTableTest {

    /** An intent, and what the table says it leaves. */
    private enum Act {
        PAUSE(true),
        TOGGLE_SHOWN_PLAYING(true),
        TOGGLE_SHOWN_STOPPED(false),
        PLAY(false),
        NEXT(false),
        APP_STOP(true),
        APP_START(false);

        private final boolean silence;

        Act(boolean silence) {
            this.silence = silence;
        }

        boolean pressed() {
            return this != APP_STOP && this != APP_START;
        }
    }

    private enum End {
        RAN,
        OFFLINE,
        QUEUE_FULL,
        EXPIRED,
        FAILED
    }

    static Stream<Arguments> pairs() {
        List<Arguments> all = new ArrayList<>();
        for (Act first : Act.values()) {
            for (Act second : Act.values()) {
                for (End end : second.pressed() ? End.values() : new End[] {End.RAN}) {
                    all.add(Arguments.of(first, second, end));
                }
            }
        }
        return all.stream();
    }

    @ParameterizedTest(name = "{0} then {1}, which {2}")
    @MethodSource("pairs")
    void theLastIntentDecides(Act first, Act second, End end) throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.ramping(1, 2))) {
            relay.rig.sonos.publish(Topologies.groups(2, new int[] {1}, new int[] {2}));
            relay.playsDirectly(1);
            relay.advance(Duration.ofMinutes(1));

            act(relay, first, End.RAN);
            act(relay, second, end);

            assertThat(relay.counts.silent(RelayScript.player(1))).isEqualTo(second.silence);
        }
    }

    private static void act(RelayRig relay, Act act, End end) throws Exception {
        if (act == Act.APP_STOP) {
            reports(relay, TransportState.TRANSITIONING);
            reports(relay, TransportState.STOPPED);
        } else if (act == Act.APP_START) {
            reports(relay, TransportState.STOPPED);
            reports(relay, TransportState.PLAYING);
        } else {
            press(relay, act, end);
        }
    }

    private static void press(RelayRig relay, Act act, End end) throws Exception {
        if (act == Act.TOGGLE_SHOWN_PLAYING) {
            reports(relay, TransportState.PLAYING);
            relay.rig.sonos.transportOf(1, TransportState.PLAYING);
        } else if (act == Act.TOGGLE_SHOWN_STOPPED) {
            reports(relay, TransportState.STOPPED);
            relay.rig.sonos.transportOf(1, TransportState.STOPPED);
        }
        TransportSpec.Action action = switch (act) {
            case PAUSE -> TransportSpec.Action.PAUSE;
            case PLAY -> TransportSpec.Action.PLAY;
            case NEXT -> TransportSpec.Action.NEXT;
            default -> TransportSpec.Action.PLAYPAUSE;
        };
        switch (end) {
            case RAN -> command(relay, action);
            case OFFLINE -> {
                relay.rig.sonos.statusOf(1, false, false);
                relay.rig.sonos.statusChanged(1);
                assertThatThrownBy(() -> relay.commands.transport(key(relay, 1), action, "test"))
                    .isInstanceOf(CommandRejectedException.class);
                relay.rig.sonos.statusOf(1, true, false);
                relay.rig.sonos.statusChanged(1);
            }
            case QUEUE_FULL -> full(relay, action);
            case EXPIRED -> {
                Gate held = hold(relay);
                relay.commands.transport(key(relay, 1), action, "test");
                relay.advance(Duration.ofMinutes(2));
                held.release();
                relay.settle();
            }
            case FAILED -> {
                for (Step step : new Step[] {Step.PAUSE, Step.PLAY, Step.NEXT}) {
                    relay.rig.sonos.failNext(step, 1, new CallResult.Refused<Void>(
                        Refusal.NOT_COORDINATOR_OR_UNPLAYABLE, 800, step));
                }
                command(relay, action);
                relay.rig.sonos.healAll();
            }
        }
    }

    private static void command(RelayRig relay, TransportSpec.Action action) throws Exception {
        relay.commands.transport(key(relay, 1), action, "test");
        relay.settle();
    }

    /** Holds the room's queue at a call of its own. */
    private static Gate hold(RelayRig relay) throws Exception {
        Gate held = relay.rig.sonos.hold(Step.SET_VOLUME, 1);
        relay.commands.setVolume(key(relay, 1), Bodies.json("{\"volume\":20}"), "test");
        held.awaitEntered();
        return held;
    }

    private static void full(RelayRig relay, TransportSpec.Action action) throws Exception {
        Gate held = hold(relay);
        List<CommandId> waiting = new ArrayList<>();
        assertThatThrownBy(() -> {
            for (int more = 0; more < 1000; more++) {
                waiting.add(relay.rig.queues.enqueue(relay.rig.room(1), new Marker(), "test"));
            }
        }).isInstanceOf(CommandRejectedException.class);
        assertThatThrownBy(() -> relay.commands.transport(key(relay, 1), action, "test"))
            .isInstanceOf(CommandRejectedException.class);
        held.release();
        relay.rig.await(waiting.getLast());
        relay.settle();
    }
}
