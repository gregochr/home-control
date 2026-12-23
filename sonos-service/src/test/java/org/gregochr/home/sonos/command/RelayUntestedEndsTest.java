package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.sonos.config.QueuedReloads;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.Verdict;
import org.gregochr.home.sonos.testing.FakeStation;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Ends of the relay's decisions that only one reason reaches. */
class RelayUntestedEndsTest {

    private static final String NEW_URI = "x-sonosapi-stream:s9?sid=254";

    private final List<ReloadSpec.Result> results = new CopyOnWriteArrayList<>();

    private ReloadSpec spec(RelayRig relay, String uri, ReloadSpec.Move move, Favourite copy, RelayGate gate) {
        return new ReloadSpec(RelayScript.player(1), new ReloadSpec.Target(RelayRig.id(), RelayRig.ALIAS, uri, copy),
            move, () -> true, relay.rig.relayHook.windows, gate, results::add);
    }

    private static void run(RelayRig relay, ReloadSpec spec) throws Exception {
        relay.rig.sonos.clearCalls();
        relay.rig.await(new QueuedReloads(relay.rig.queues).enqueue(relay.rig.room(1), spec).orElseThrow());
    }

    private static ReloadSpec.Move toStation() {
        return ReloadSpec.Move.toStation(Set.of(TransportState.values()), Set.of());
    }

    private static Favourite copy() {
        return RelayRig.favourites(RelayRig.URI).get(0);
    }

    @ParameterizedTest
    @CsvSource({"true, SENT", "false, FAILED"})
    void aFailedBrowseStopsAReloadToTheStationOnlyWithoutAKeptCopy(boolean kept, ReloadSpec.Result expected)
            throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1), false)) {
            relay.shows(1, TransportState.STOPPED, relay.relayUri());
            relay.rig.sonos.favouritesAre(new CallResult.TimedOut<>(Step.BROWSE, false));

            run(relay, spec(relay, RelayRig.URI, toStation(), kept ? copy() : null, relay.plays));

            assertThat(results).containsExactly(expected);
            assertThat(relay.loads()).hasSize(kept ? 1 : 0);
        }
    }

    @Test
    void aFavouriteWhoseAddressHasChangedSinceItWasLearnedIsNotMovedToTheRelay() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1), false)) {
            relay.shows(1, TransportState.PLAYING, RelayRig.URI);
            relay.rig.sonos.favouritesAre(new CallResult.Ok<>(RelayRig.favourites(NEW_URI)));

            run(relay, spec(relay, RelayRig.URI,
                ReloadSpec.Move.toRelay(relay.relayUri(), Set.of(TransportState.PLAYING)), null, relay.plays));

            assertThat(results).containsExactly(ReloadSpec.Result.SKIPPED);
            assertThat(relay.loads()).isEmpty();
        }
    }

    @Test
    void aReloadThatKnowsNoAddressLoadsTheFavouriteAsItIsListed() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1), false)) {
            relay.listed();
            relay.shows(1, TransportState.STOPPED, relay.relayUri());

            run(relay, spec(relay, null, toStation(), null, relay.plays));

            assertThat(results).containsExactly(ReloadSpec.Result.SENT);
            assertThat(relay.loads()).containsExactly("load(1,own,keep)");
        }
    }

    @Test
    void theOutcomeIsToldBeforeTheGateIsLetGo() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1), false)) {
            relay.listed();
            relay.shows(1, TransportState.PLAYING, RelayRig.URI);
            List<ReloadSpec.Result> atRelease = new CopyOnWriteArrayList<>();
            RelayGate gate = new RelayGate() {
                @Override
                public <T> T send(org.gregochr.home.sonos.device.PlayerId coordinator, String favouriteId,
                                  Supplier<T> open, Supplier<T> closed) {
                    T value = open.get();
                    atRelease.addAll(results);
                    return value;
                }

                @Override
                public boolean closed() {
                    return false;
                }

                @Override
                public void took(String favouriteId, String alias, Favourite favourite) {
                }
            };

            run(relay, spec(relay, RelayRig.URI,
                ReloadSpec.Move.toRelay(relay.relayUri(), Set.of(TransportState.PLAYING)), null, gate));

            assertThat(atRelease).containsExactly(ReloadSpec.Result.SENT);
        }
    }

    @ParameterizedTest
    @CsvSource({"own, false, true", "other, false, false", "other, true, true"})
    void aRampCoversARoomItRunsOnOrTracks(String on, boolean tracks, boolean covered) {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            var mine = rig.room(1);
            var other = rig.room(2);
            RampView view = mock(RampView.class);
            when(view.bases()).thenReturn(tracks ? Map.of(mine, 1L) : Map.of());
            var ramped = "own".equals(on) ? mine : other;

            assertThat(RampCover.covers(rig.states.catalogue(), Set.of(RelayScript.player(1)),
                room -> room.equals(ramped) ? Optional.of(view) : Optional.empty(), room -> false))
                .isEqualTo(covered);
        }
    }

    private static FakeStation learned(RelayScript script) {
        script.relay.directory.judged(RelayRig.id(), script.relay.directory.learn(RelayRig.id(), RelayRig.URI,
            TrackAddress.of(RelayRig.TRACK).orElseThrow()), Verdict.SUITABLE);
        return script.relay.stations.get(0);
    }

    private static RelayRoom heard(RelayScript script, String media, TransportState transport) {
        RelayRoom room = script.room(1);
        room.media = media;
        room.transport = transport;
        return room;
    }

    @ParameterizedTest
    @CsvSource({"false, 0", "true, 1"})
    void aQuietRoomIsGivenItsOwnAddressOnlyIfItsStationTurnedItAway(boolean refused, int sends) {
        try (RelayScript script = new RelayScript(1)) {
            FakeStation station = learned(script);
            station.refused = refused;
            heard(script, script.relay.relayUri(), TransportState.STOPPED).give(RelayRig.id(), station);

            script.fallbacks.watch(RelayScript.player(1));

            assertThat(script.sent).hasSize(sends);
        }
    }

    @ParameterizedTest
    @CsvSource({"PLAYING, 0", "STOPPED, 5"})
    void aTickThatSendsAnOwedRoomSendsItNothingElse(TransportState transport, int tries) {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = heard(script, script.relay.relayUri(), transport);
            room.owed = new RelayRoom.Owed(RelayRig.id(), () -> true, tries);
            // A ramp's answer releases the room at once, so only the tick's own end stops a second send.
            script.answer(ReloadSpec.Result.RAMP);

            script.fallbacks.watch(RelayScript.player(1));

            assertThat(script.sent).hasSize(1);
        }
    }

    @Test
    void givingUpOnADebtStillLooksAtWhatTheRoomIsHeardOnNow() {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = heard(script, script.relay.relayUri(), TransportState.PLAYING);
            room.owed = new RelayRoom.Owed(org.gregochr.home.sonos.device.FavouriteIds.of(RelayRig.OTHER),
                () -> true, RelayFallbacks.OWED_TRIES);

            script.fallbacks.watch(RelayScript.player(1));

            assertThat(script.sent).singleElement()
                .satisfies(spec -> assertThat(spec.favourite().id()).isEqualTo(RelayRig.id()));
        }
    }

    @ParameterizedTest
    @CsvSource({"5, false, 0", "4, false, 1", "0, true, 0"})
    void aLeftOverRoomIsTriedOnlyWithTriesLeftAndNothingOnItsWay(int recoveries, boolean busy, int sends) {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = heard(script, script.relay.relayUri(), TransportState.STOPPED);
            room.leftOver = true;
            room.recoveries = recoveries;
            if (busy) {
                room.claim();
            }

            script.handBack.recover();

            assertThat(script.sent).hasSize(sends);
        }
    }

    @ParameterizedTest
    @CsvSource({"none, relay, true", "direct, relay, true", "relayed, relay, false", "none, ownThenRelay, false",
        "none, own, false"})
    void aRoomIsLeftOverOnlyIfItsFirstReportNamesARelayAddressThisRunDidNotGive(String intent, String reports,
            boolean leftOver) {
        try (RelayRig relay = new RelayRig(SonosRig.of(1), false)) {
            RelayRoom room = relay.plays.rooms().of(RelayScript.player(1));
            if (!"none".equals(intent)) {
                room.played(new RelayRoom.Intent(RelayRig.id(), RelayRig.URI, "relayed".equals(intent), false));
            }

            if (reports.startsWith("own")) {
                relay.shows(1, TransportState.STOPPED, RelayRig.URI);
            }
            if (!"own".equals(reports)) {
                relay.shows(1, TransportState.STOPPED, relay.relayUri());
            }

            assertThat(room.leftOver).isEqualTo(leftOver);
        }
    }

    @Test
    void aRoomHoldingSomethingThatIsNoFavouriteIsNotRead() {
        try (RelayScript script = new RelayScript(1)) {
            heard(script, "x-rincon-queue:1", TransportState.PLAYING);
            script.relay.rig.sonos.clearCalls();

            script.learning.watch(RelayScript.player(1));

            assertThat(script.relay.rig.sonos.calls()).isEmpty();
        }
    }

    @Test
    void oneOfTwoFavouritesOfAStationIsLearnedThoughTheServiceStartedNeither() {
        try (RelayScript script = new RelayScript(1)) {
            script.relay.rig.states.favouritesLoaded(List.of(
                RelayRig.radio(RelayRig.FAVOURITE, "Radio One", RelayRig.URI),
                RelayRig.radio("FV:2/3", "Twin", RelayRig.URI)));
            script.relay.rig.sonos.loadedOf(1, RelayRig.URI, RelayRig.TRACK);
            script.relay.rig.sonos.transportOf(1, TransportState.PLAYING);
            heard(script, RelayRig.URI, TransportState.PLAYING);

            script.learning.watch(RelayScript.player(1));

            assertThat(script.relay.stations).hasSize(1);
        }
    }

    @Test
    void noRelayIsNeverShuttingDown() {
        assertThat(RelayHook.NONE.closed()).isFalse();
    }

    @Test
    void switchedOffNothingUnknownIsWanted() {
        try (RelayRig relay = new RelayRig(SonosRig.of(1), false)) {
            assertThat(relay.directory.wantsLearning(RelayRig.id(), RelayRig.URI)).isFalse();
        }
    }
}
