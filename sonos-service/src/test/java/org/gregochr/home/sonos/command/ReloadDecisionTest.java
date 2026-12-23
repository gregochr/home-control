package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.sonos.config.QueuedReloads;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/** What one queued reload sends, what it says became of it and how its command ends. */
class ReloadDecisionTest {

    private static final CallResult.Refused<Object> REFUSED =
        new CallResult.Refused<>(Refusal.OTHER, 800, Step.PLAY);

    private final List<ReloadSpec.Result> results = new CopyOnWriteArrayList<>();

    private static RelayRig direct() throws Exception {
        RelayRig relay = new RelayRig(SonosRig.of(1), false);
        relay.playsDirectly(1);
        relay.rig.sonos.clearCalls();
        return relay;
    }

    private static ReloadSpec.Target target(Favourite copy) {
        return new ReloadSpec.Target(RelayRig.id(), RelayRig.ALIAS, RelayRig.URI, copy);
    }

    private ReloadSpec spec(RelayRig relay, ReloadSpec.Move move, Favourite copy) {
        return new ReloadSpec(RelayScript.player(1), target(copy), move, () -> true, relay.rig.relayHook.windows,
            relay.plays, results::add);
    }

    private static ReloadSpec.Move toRelay(RelayRig relay) {
        return ReloadSpec.Move.toRelay(relay.relayUri(), Set.of(TransportState.PLAYING));
    }

    private static ReloadSpec.Move toStation(boolean play) {
        return ReloadSpec.Move.toStation(Set.of(TransportState.values()),
            play ? Set.of(TransportState.values()) : Set.of());
    }

    private static Outcome run(RelayRig relay, ReloadSpec spec) throws Exception {
        CommandId id = new QueuedReloads(relay.rig.queues).enqueue(relay.rig.room(1), spec).orElseThrow();
        relay.rig.await(id);
        return relay.rig.queues.outcomes().find(id).orElseThrow().outcome();
    }

    /** Runs the action inside the nth Play, before it is answered. */
    private static void atPlay(RelayRig relay, int nth, Runnable action) {
        AtomicInteger plays = new AtomicInteger();
        relay.rig.sonos.onCall(call -> {
            if (call.equals("play(1)") && plays.incrementAndGet() == nth) {
                action.run();
            }
        });
    }

    private static List<String> sends(RelayRig relay) {
        return new ArrayList<>(relay.rig.sonos.calls().stream()
            .filter(call -> call.startsWith("load(") || call.equals("play(1)")).toList());
    }

    @ParameterizedTest
    @CsvSource({"paused, FELL_BACK", "otherMedia, MOVED_ON", "transitioning, SENT", "noMedia, OWED"})
    void somethingThatHappensDuringTheSecondPlayIsNotUndone(String what, ReloadSpec.Result expected)
            throws Exception {
        try (RelayRig relay = direct()) {
            relay.rig.sonos.failAlways(Step.PLAY, 1, REFUSED);
            atPlay(relay, 2, () -> meanwhile(relay, what, relay.relayUri()));

            run(relay, spec(relay, toRelay(relay), null));

            assertThat(results).containsExactly(expected);
            assertThat(sends(relay)).containsExactly("load(1,relay,play)", "play(1)", "play(1)");
        }
    }

    @ParameterizedTest
    @CsvSource({"paused, FELL_BACK", "otherMedia, MOVED_ON", "stopped, OWED", "noMedia, OWED",
        "playingStation, FELL_BACK", "stoppedStation, OWED"})
    void theStationLoadedAfterTheRelayIsReadWhenItsPlayFails(String what, ReloadSpec.Result expected)
            throws Exception {
        try (RelayRig relay = direct()) {
            relay.rig.sonos.failAlways(Step.PLAY, 1, REFUSED);
            atPlay(relay, 3, () -> meanwhile(relay, what, RelayRig.URI));

            run(relay, spec(relay, toRelay(relay), null));

            assertThat(results).containsExactly(expected);
            assertThat(sends(relay)).containsExactly("load(1,relay,play)", "play(1)", "play(1)",
                "load(1,own,play)", "play(1)");
        }
    }

    private static void meanwhile(RelayRig relay, String what, String loaded) {
        switch (what) {
            case "paused" -> relay.rig.sonos.transportOf(1, TransportState.PAUSED);
            case "transitioning" -> relay.rig.sonos.transportOf(1, TransportState.TRANSITIONING);
            case "otherMedia" -> relay.rig.sonos.loadedOf(1, "x-rincon-queue:1", null);
            case "noMedia" -> relay.rig.sonos.loadedOf(1, null, null);
            case "playingStation" -> relay.rig.sonos.transportOf(1, TransportState.PLAYING);
            default -> relay.rig.sonos.loadedOf(1, loaded, null);
        }
    }

    @Test
    void aSecondReadThatFailsStartsNothingMore() throws Exception {
        try (RelayRig relay = direct()) {
            relay.rig.sonos.failAlways(Step.PLAY, 1, REFUSED);
            atPlay(relay, 2, () -> relay.rig.sonos.failAlways(Step.TRANSPORT_INFO, 1,
                new CallResult.TimedOut<>(Step.PLAY, false)));

            run(relay, spec(relay, toRelay(relay), null));

            assertThat(results).containsExactly(ReloadSpec.Result.OWED);
            assertThat(sends(relay)).containsExactly("load(1,relay,play)", "play(1)", "play(1)");
        }
    }

    @ParameterizedTest
    @EnumSource(value = Step.class, names = {"BROWSE", "READ_TOPOLOGY", "TRANSPORT_INFO"})
    void aReadThatFailsIsTheCommandsOutcomeAndTheRoomIsReleased(Step step) throws Exception {
        try (RelayRig relay = direct()) {
            relay.listed();
            relay.rig.sonos.failAlways(step, 1, new CallResult.TimedOut<>(Step.PLAY, false));

            Outcome outcome = run(relay, spec(relay, toRelay(relay), null));

            assertThat(results).containsExactly(ReloadSpec.Result.FAILED);
            assertThat(outcome).isInstanceOfSatisfying(Outcome.Failed.class,
                failed -> assertThat(failed.problem().title()).isEqualTo("Device timeout"));
        }
    }

    @Test
    void aMoveToTheRelayWithAFailedBrowseFailsThoughACopyIsKept() throws Exception {
        try (RelayRig relay = direct()) {
            relay.rig.sonos.favouritesAre(new CallResult.TimedOut<>(Step.PLAY, false));

            run(relay, spec(relay, toRelay(relay), RelayRig.favourites(RelayRig.URI).get(0)));

            assertThat(results).containsExactly(ReloadSpec.Result.FAILED);
        }
    }

    @Test
    void aReloadThatThrowsStillSaysItFailed() throws Exception {
        try (RelayRig relay = direct()) {
            relay.rig.sonos.onCall(call -> {
                if (call.equals("playing(1)")) {
                    throw new IllegalStateException("broken");
                }
            });

            run(relay, spec(relay, toRelay(relay), null));

            assertThat(results).containsExactly(ReloadSpec.Result.FAILED);
        }
    }

    @Test
    void theFavouritesAreReadAgainOnlyWhenTheFavouriteIsNotListed() throws Exception {
        try (RelayRig relay = direct()) {
            int before = relay.rig.refreshCount();
            run(relay, spec(relay, toRelay(relay), null));
            assertThat(relay.rig.refreshCount()).isEqualTo(before);

            relay.rig.sonos.favouritesAre(new CallResult.Ok<>(List.of()));
            run(relay, spec(relay, toRelay(relay), null));

            assertThat(relay.rig.refreshCount()).isEqualTo(before + 1);
        }
    }

    @Test
    void aReloadThatIsSentSaysSoSucceedsAndItsStopIsExpectedUntilItPlays() throws Exception {
        try (RelayRig relay = direct()) {
            String room = relay.rig.states.catalogue().roomOf(RelayScript.player(1)).orElseThrow().id();
            ReloadWindows windows = relay.rig.relayHook.windows;

            Outcome outcome = run(relay, spec(relay, toRelay(relay), null));

            assertThat(results).containsExactly(ReloadSpec.Result.SENT);
            assertThat(outcome).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(windows.stopping(room)).isTrue();
            windows.playing(room);
            assertThat(windows.stopping(room)).isFalse();
        }
    }

    @Test
    void aMoveAfterTheGateIsClosedIsSkippedAndSucceeds() throws Exception {
        try (RelayRig relay = direct()) {
            relay.plays.close(java.time.Duration.ZERO);

            Outcome outcome = run(relay, spec(relay, toRelay(relay), null));

            assertThat(results).containsExactly(ReloadSpec.Result.SKIPPED);
            assertThat(outcome).isEqualTo(new Outcome.Succeeded(true, null));
        }
    }

    @Test
    void aStationLoadThatFailsWithoutAPlayFailsAndSaysWhy() throws Exception {
        try (RelayRig relay = direct()) {
            relay.shows(1, TransportState.PLAYING, relay.relayUri());
            relay.rig.sonos.failAlways(Step.SET_URI, 1, new CallResult.TimedOut<>(Step.PLAY, false));

            Outcome outcome = run(relay, spec(relay, toStation(false), null));

            assertThat(results).containsExactly(ReloadSpec.Result.FAILED);
            assertThat(outcome).isInstanceOf(Outcome.Failed.class);
        }
    }

    @Test
    void theStationGivenBackToARoomIsNamedInItsState() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1), false)) {
            relay.listed();
            relay.shows(1, TransportState.STOPPED, relay.relayUri());

            run(relay, spec(relay, toStation(false), null));
            relay.reportsBack(1);

            assertThat(relay.reported(1).favourite()).isEqualTo(RelayRig.ALIAS);
        }
    }

    @ParameterizedTest
    @CsvSource({"true, FAILED", "false, SENT"})
    void anAddressWithNothingBehindItIsClearedAndTheAnswerIsTheOutcome(boolean fails, ReloadSpec.Result expected)
            throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1), false)) {
            relay.rig.sonos.favouritesAre(new CallResult.Ok<>(List.of()));
            relay.shows(1, TransportState.STOPPED, relay.relayUri());
            if (fails) {
                relay.rig.sonos.failAlways(Step.SET_URI, 1, new CallResult.TimedOut<>(Step.SET_URI, false));
            }
            var nothing = new ReloadSpec.Target(RelayKeys.listed(), null, null, null);

            Outcome outcome = run(relay, new ReloadSpec(RelayScript.player(1), nothing, toStation(false), () -> true,
                relay.rig.relayHook.windows, relay.plays, results::add));

            assertThat(results).containsExactly(expected);
            assertThat(outcome instanceof Outcome.Failed).isEqualTo(fails);
        }
    }

    @ParameterizedTest
    @CsvSource({"false, false, FAILED", "false, true, OWED", "true, false, OWED"})
    void aLoadTheSpeakerCertainlyRefusedOwesNothingUnlessTheRoomWasOwedAlready(boolean owed, boolean unsure,
                                                                              ReloadSpec.Result expected)
            throws Exception {
        try (RelayRig relay = direct()) {
            relay.shows(1, TransportState.STOPPED, relay.relayUri());
            relay.rig.sonos.failAlways(Step.SET_URI, 1, unsure ? new CallResult.TimedOut<>(Step.SET_URI, false)
                : new CallResult.Refused<>(Refusal.OTHER, 800, Step.SET_URI));

            run(relay, spec(relay, new ReloadSpec.Move(null, Set.of(TransportState.STOPPED),
                Set.of(TransportState.STOPPED), owed), null));

            assertThat(results).containsExactly(expected);
        }
    }
}
