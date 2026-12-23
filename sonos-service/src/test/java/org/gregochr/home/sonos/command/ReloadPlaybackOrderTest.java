package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.config.QueuedReloads;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The speaker's direct read is the last thing a move to the relay waits for: what happens to the room during any
 * earlier wait is seen, and no events need report it (a stop pressed in the Sonos app changes neither the URI nor a
 * command count).
 */
class ReloadPlaybackOrderTest {

    private final List<ReloadSpec.Result> results = new CopyOnWriteArrayList<>();

    private static RelayRig loaded(SonosRig rig, TransportState state) {
        RelayRig relay = new RelayRig(rig, false);
        relay.listed();
        relay.shows(1, state, RelayRig.URI);
        relay.rig.sonos.clearCalls();
        return relay;
    }

    private Outcome reload(RelayRig relay, RelayGate gate) throws Exception {
        ReloadSpec spec = new ReloadSpec(RelayScript.player(1),
            new ReloadSpec.Target(RelayRig.id(), RelayRig.ALIAS, RelayRig.URI, null),
            ReloadSpec.Move.toRelay(relay.relayUri(), Set.of(TransportState.PLAYING)), () -> true,
            relay.rig.relayHook.windows, gate, results::add);
        CommandId id = new QueuedReloads(relay.rig.queues).enqueue(relay.rig.room(1), spec).orElseThrow();
        relay.rig.await(id);
        return relay.rig.queues.outcomes().find(id).orElseThrow().outcome();
    }

    private static List<String> sends(RelayRig relay) {
        return relay.rig.sonos.calls().stream()
            .filter(call -> call.startsWith("load(") || call.startsWith("play(")).toList();
    }

    @ParameterizedTest
    @CsvSource({"gate, STOPPED", "gate, PAUSED", "note, STOPPED", "note, PAUSED"})
    void aRoomStoppedInTheSonosAppDuringAWaitIsSentNothing(String where, TransportState pressed) throws Exception {
        try (RelayRig relay = loaded(SonosRig.of(1), TransportState.PLAYING)) {
            Outcome outcome = reload(relay, TestGates.waiting(relay, where,
                () -> relay.rig.sonos.transportOf(1, pressed)));

            assertThat(results).containsExactly(ReloadSpec.Result.SKIPPED);
            assertThat(outcome).isEqualTo(new Outcome.Succeeded(true, null));
            assertThat(sends(relay)).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"gate", "note"})
    void aRoomThatIsPlayingByTheEndOfTheWaitIsMoved(String where) throws Exception {
        try (RelayRig relay = loaded(SonosRig.of(1), TransportState.STOPPED)) {
            reload(relay, TestGates.waiting(relay, where,
                () -> relay.rig.sonos.transportOf(1, TransportState.PLAYING)));

            assertThat(results).containsExactly(ReloadSpec.Result.SENT);
            assertThat(sends(relay)).containsExactly("load(1,relay,play)", "play(1)");
        }
    }

    @Test
    void aReadThatFailsInsideTheGateSendsNothingAndLetsTheGateGo() throws Exception {
        try (RelayRig relay = loaded(SonosRig.of(1), TransportState.PLAYING)) {
            relay.rig.sonos.failAlways(Step.TRANSPORT_INFO, 1, new CallResult.TimedOut<>(Step.PLAY, false));

            Outcome outcome = reload(relay, relay.plays);

            assertThat(results).containsExactly(ReloadSpec.Result.FAILED);
            assertThat(outcome).isInstanceOf(Outcome.Failed.class);
            assertThat(sends(relay)).isEmpty();
            // Returns at once only if nothing still holds the gate.
            assertTimeoutPreemptively(TestPatience.NETWORK, () -> relay.plays.close(Duration.ofHours(1)));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"gate", "note", "read"})
    void aRampAcceptedDuringAWaitHoldsTheMoveBack(String where) throws Exception {
        try (RelayRig relay = loaded(SonosRig.ramping(1), TransportState.PLAYING)) {
            String room = relay.rig.room(1).path().substring("rooms/".length());
            relay.rig.sonos.volumeOf(1, 40);
            relay.rig.sonos.report(1, Bodies.volume(40));
            Runnable ramp = () -> {
                try {
                    relay.commands.ramp(room, Bodies.json("""
                        {"rampKey":"r1","curve":"linear","from":40,"to":20,"durationMs":5000}"""), "test");
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            };
            relay.rig.sonos.onCall(call -> {
                if ("read".equals(where) && "playing(1)".equals(call)) {
                    ramp.run();
                }
            });

            reload(relay, TestGates.waiting(relay, where, ramp));

            assertThat(results).containsExactly(ReloadSpec.Result.RAMP);
            assertThat(sends(relay)).isEmpty();
        }
    }

    @Test
    void aGroupRampStartedOnARoomThatHasSinceLeftStillHoldsTheMoveBack() throws Exception {
        try (RelayRig relay = loaded(SonosRig.ramping(1, 2), TransportState.PLAYING)) {
            relay.rig.sonos.volumeOf(2, 40);
            relay.rig.sonos.report(2, Bodies.volume(40));
            String room = relay.rig.room(2).path().substring("rooms/".length());
            relay.commands.ramp(room, Bodies.json("""
                {"rampKey":"r1","curve":"linear","from":40,"to":20,"durationMs":5000}"""), "test");
            Eventually.await("the ramp", () -> relay.rig.queues.ledger().ramp(relay.rig.room(2))
                .filter(view -> view.bases().containsKey(relay.rig.room(1))).isPresent());
            // Regrouped in the Sonos app: room 2, where the ramp is, is no longer with room 1.
            relay.rig.sonos.publish(Topologies.of(3, 1, 2));

            reload(relay, relay.plays);

            assertThat(results).containsExactly(ReloadSpec.Result.RAMP);
            assertThat(sends(relay)).isEmpty();
        }
    }

    @Test
    void nothingTakesTheQueuesMonitorBetweenTheSpeakersReadAndTheSend() throws Exception {
        try (RelayRig relay = loaded(SonosRig.of(1), TransportState.PLAYING)) {
            CountDownLatch held = new CountDownLatch(1);
            CountDownLatch sent = new CountDownLatch(1);
            CountDownLatch sentWhileHeld = new CountDownLatch(1);
            Thread holder = Thread.ofPlatform().daemon().unstarted(() -> {
                synchronized (relay.rig.queues) {
                    held.countDown();
                    if (await(sent)) {
                        sentWhileHeld.countDown();
                    }
                }
            });
            relay.rig.sonos.onCall(call -> {
                if ("playing(1)".equals(call)) {
                    holder.start();
                    await(held);
                } else if ("play(1)".equals(call)) {
                    sent.countDown();
                }
            });

            reload(relay, relay.plays);

            holder.join(TestPatience.NETWORK);
            assertThat(sentWhileHeld.getCount()).isZero();
            assertThat(results).containsExactly(ReloadSpec.Result.SENT);
        }
    }

    @Test
    void aMemberWithNoRoomInTheCatalogueHasNothingPreparedSoNothingIsSent() throws Exception {
        try (RelayRig relay = loaded(SonosRig.of(1), TransportState.PLAYING)) {
            relay.rig.sonos.readsAnswer(new CallResult.Ok<>(Topologies.groups(2, new int[] {1, 2})));

            reload(relay, relay.plays);

            assertThat(results).containsExactly(ReloadSpec.Result.SKIPPED);
            assertThat(sends(relay)).isEmpty();
        }
    }

    private static boolean await(CountDownLatch latch) {
        try {
            return latch.await(TestPatience.NETWORK.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
