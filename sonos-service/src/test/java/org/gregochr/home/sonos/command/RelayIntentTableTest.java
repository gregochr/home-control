package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.key;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.reports;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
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
        PREVIOUS(false),
        FAVOURITE(false),
        STREAM(false),
        ITEM(false),
        FADE_OFF(true),
        APP_STOP(true),
        APP_START(false);

        private final boolean silence;

        Act(boolean silence) {
            this.silence = silence;
        }

        /** Whether its command can end in more ways than one: a report cannot, and a fade counts once sent. */
        boolean pressed() {
            return this != APP_STOP && this != APP_START && this != FADE_OFF;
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
        } else if (act == Act.FADE_OFF) {
            RelayDebtRulesTest.ramp(relay, 1, true);
            relay.settle();
            // It counts once it has ended and its own pause has gone out: each step of it is scheduled in turn.
            for (int step = 0; step < 20; step++) {
                relay.advance(Duration.ofMillis(200));
                relay.settle();
            }
            assertThat(relay.rig.sonos.calls()).contains("pause(1)");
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
        Supplier<CommandId> wish = wish(relay, act);
        switch (end) {
            case RAN -> command(relay, wish);
            case OFFLINE -> {
                relay.rig.sonos.statusOf(1, false, false);
                relay.rig.sonos.statusChanged(1);
                assertThatThrownBy(wish::get).isInstanceOf(CommandRejectedException.class);
                relay.rig.sonos.statusOf(1, true, false);
                relay.rig.sonos.statusChanged(1);
            }
            case QUEUE_FULL -> full(relay, wish);
            case EXPIRED -> {
                Gate held = hold(relay);
                wish.get();
                relay.advance(Duration.ofMinutes(2));
                held.release();
                relay.settle();
            }
            case FAILED -> {
                for (Step step : new Step[] {Step.PAUSE, Step.PLAY, Step.NEXT, Step.PREVIOUS}) {
                    relay.rig.sonos.failNext(step, 1, new CallResult.Refused<Void>(
                        Refusal.NOT_COORDINATOR_OR_UNPLAYABLE, 800, step));
                }
                command(relay, wish);
                relay.rig.sonos.healAll();
            }
        }
    }

    /** The command the press sends, for room 1. */
    private static Supplier<CommandId> wish(RelayRig relay, Act act) {
        String room = key(relay, 1);
        return switch (act) {
            case FAVOURITE -> () -> relay.commands.favourite(room, RelayRig.ALIAS, null, "test");
            case STREAM -> () -> relay.commands.stream(room,
                Bodies.json("{\"url\":\"http://stream.example.com/a.mp3\",\"title\":\"A\"}"), "test");
            case ITEM -> () -> relay.commands.item(room,
                Bodies.json("{\"item\":{\"provider\":\"apple-music\",\"type\":\"album\",\"id\":\"1\"}}"),
                "test");
            default -> () -> relay.commands.transport(room, action(act), "test");
        };
    }

    private static TransportSpec.Action action(Act act) {
        return switch (act) {
            case PAUSE -> TransportSpec.Action.PAUSE;
            case PLAY -> TransportSpec.Action.PLAY;
            case NEXT -> TransportSpec.Action.NEXT;
            case PREVIOUS -> TransportSpec.Action.PREVIOUS;
            default -> TransportSpec.Action.PLAYPAUSE;
        };
    }

    private static void command(RelayRig relay, Supplier<CommandId> wish) throws Exception {
        wish.get();
        relay.settle();
    }

    /** Holds the room's queue at a call of its own. */
    private static Gate hold(RelayRig relay) throws Exception {
        Gate held = relay.rig.sonos.hold(Step.SET_VOLUME, 1);
        relay.commands.setVolume(key(relay, 1), Bodies.json("{\"volume\":20}"), "test");
        held.awaitEntered();
        return held;
    }

    private static void full(RelayRig relay, Supplier<CommandId> wish) throws Exception {
        Gate held = hold(relay);
        List<CommandId> waiting = new ArrayList<>();
        assertThatThrownBy(() -> {
            for (int more = 0; more < 1000; more++) {
                waiting.add(relay.rig.queues.enqueue(relay.rig.room(1), new Marker(), "test"));
            }
        }).isInstanceOf(CommandRejectedException.class);
        assertThatThrownBy(wish::get).isInstanceOf(CommandRejectedException.class);
        held.release();
        relay.rig.await(waiting.getLast());
        relay.settle();
    }
}
