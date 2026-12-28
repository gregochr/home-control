package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import org.gregochr.home.sonos.room.StationIds;
import org.gregochr.home.sonos.config.QueuedReloads;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.RelayKey;
import org.gregochr.home.sonos.room.RelayUris;
import org.gregochr.home.sonos.relay.Verdict;
import org.gregochr.home.sonos.testing.FakeStation;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Small decisions of the relay that only show in what is noted, queued or kept. */
class RelaySurvivorTest {

    private final List<ReloadSpec.Result> results = new CopyOnWriteArrayList<>();

    private void reload(RelayRig relay, ReloadSpec.Target target, ReloadSpec.Move move) throws Exception {
        ReloadSpec spec = new ReloadSpec(RelayScript.player(1), target, move, () -> true,
            relay.rig.relayHook.windows, relay.plays, results::add);
        relay.rig.await(new QueuedReloads(relay.rig.queues).enqueue(relay.rig.room(1), spec).orElseThrow());
    }

    @Test
    void onlyTheFavouriteOfBothTheIdAndTheUriIsListed() {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            assertThat(relay.rig.states.listed(RelayRig.id(), RelayRig.URI)).map(Favourite::title)
                .contains("Radio One");
            assertThat(relay.rig.states.listed(RelayKeys.other().favouriteId(), RelayRig.OTHER_URI))
                .map(Favourite::title).contains("Radio Two");
            assertThat(relay.rig.states.listed(RelayRig.id(), RelayRig.OTHER_URI)).isEmpty();
            assertThat(relay.rig.states.listed(RelayKeys.other().favouriteId(), RelayRig.URI)).isEmpty();
        }
    }

    @Test
    void aStationGivenForAnotherVersionIsNotTheRooms() {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            RelayRoom room = relay.plays.rooms().of(RelayScript.player(1));
            var station = new FakeStation(null);
            room.give(RelayKeys.listed(), station);

            assertThat(room.stationGivenFor(RelayKeys.listed())).contains(station);
            assertThat(room.stationGivenFor(RelayKey.of(RelayRig.id(), RelayRig.OTHER_URI))).isEmpty();
        }
    }

    @Test
    void aPlayThatTimedOutYetTookEffectKeepsItsMediaWhenTheFavouriteIsDeleted() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.listed();
            relay.shows(1, TransportState.PLAYING, RelayRig.URI);
            String own = relay.reported(1).mediaKey();
            relay.shows(1, TransportState.STOPPED, "");
            // The station is already known, so the first play goes through the relay.
            relay.directory.judged(StationIds.of(RelayRig.id(), null), relay.directory.learn(RelayRig.id(),
                RelayRig.URI,
                TrackAddress.of(RelayRig.TRACK).orElseThrow()), Verdict.SUITABLE);
            relay.rig.sonos.failAfterApplying(Step.SET_URI, 1, new CallResult.TimedOut<>(Step.SET_URI));
            relay.rig.sonos.failAlways(Step.PLAY, 1, new CallResult.TimedOut<>(Step.PLAY));
            relay.rig.runQueued(1, relay.spec());

            relay.rig.states.favouritesLoaded(List.of());
            relay.shows(1, TransportState.STOPPED, relay.relayUri());

            assertThat(relay.reported(1).mediaKey()).isEqualTo(own);
        }
    }

    @ParameterizedTest
    @CsvSource({"none, true", "relayed, false", "direct, true", "later, false"})
    void aRoomIsLeftOverOnlyIfItFirstHoldsARelayAddressThisServiceDidNotGiveIt(String what, boolean leftOver)
            throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            RelayRoom room = relay.plays.rooms().of(RelayScript.player(1));
            switch (what) {
                case "relayed" -> room.intent = new RelayRoom.Intent(RelayRig.id(), RelayRig.URI, true, false);
                case "direct" -> room.intent = new RelayRoom.Intent(RelayRig.id(), RelayRig.URI, false, false);
                case "later" -> relay.shows(1, TransportState.PLAYING, RelayRig.URI);
                default -> {
                    // Nothing was played here.
                }
            }

            relay.shows(1, TransportState.PLAYING, relay.relayUri());

            assertThat(room.leftOver).isEqualTo(leftOver);
        }
    }

    @Test
    void aFavouriteThatIsItselfARelayAddressTeachesNoStation() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            var saved = List.of(RelayRig.radio(RelayRig.FAVOURITE, "Radio One", relay.relayUri()));
            relay.rig.states.favouritesLoaded(saved);
            relay.rig.sonos.loadedOf(1, relay.relayUri(), RelayRig.TRACK);
            relay.shows(1, TransportState.PLAYING, relay.relayUri());
            // A left-over room is not looked at for learning at all; once given up on it may be.
            relay.plays.rooms().of(RelayScript.player(1)).leftOver = false;

            relay.tick();

            assertThat(relay.stations).isEmpty();
        }
    }

    @Test
    void aMoveWaitingWhenShutdownBeginsAsksNoStationAndQueuesNothing() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.judgeAtOnce = false;
            relay.playsDirectly(1);
            // The address is read, then the station judged, then the move waits to be made.
            relay.tick();
            relay.judges.remove(0).run();
            relay.tick();
            int asked = relay.stations.get(0).audioAsked();

            relay.plays.close(Duration.ZERO);
            relay.releaseJudges();
            relay.settle();

            assertThat(relay.stations.get(0).audioAsked()).isEqualTo(asked);
            assertThat(relay.reloads()).isEmpty();
        }
    }

    @Test
    void anOwedRoomThatNowHoldsSomethingElseIsOwedNothing() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            // Found stopped on the relay's address, never heard playing it: no one's stop.
            relay.listed();
            relay.shows(1, TransportState.STOPPED, relay.relayUri());
            RelayRoom room = relay.plays.rooms().of(RelayScript.player(1));
            Debts.owe(relay, RelayScript.player(1), RelayKeys.listed());
            relay.rig.sonos.loadedOf(1, "x-rincon-queue:1", null);

            relay.tick();
            relay.advance(Duration.ofSeconds(10));
            relay.tick();
            // Found gone, and waited for once, in case its reports are late.
            assertThat(room.owed).isNotNull();
            relay.advance(Duration.ofSeconds(10));
            relay.tick();

            assertThat(room.owed).isNull();
        }
    }

    @Test
    void aReloadToTheRelayForASpeakerThatLeadsNoGroupNotesNothing() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1, 2), false)) {
            relay.playsDirectly(1);
            relay.rig.sonos.publish(Topologies.grouped(2, 2, 1));

            reload(relay, new ReloadSpec.Target(RelayRig.id(), RelayRig.ALIAS, RelayRig.URI, null),
                ReloadSpec.Move.toRelay(relay.relayUri(), Set.of(TransportState.PLAYING)));

            assertThat(results).containsExactly(ReloadSpec.Result.SKIPPED);
            assertThat(relay.directory.copyHeld(RelayKeys.listed())).isEmpty();
            assertThat(relay.plays.rooms().of(RelayScript.player(1)).sentToRelay()).isEmpty();
        }
    }

    @Test
    void aReloadThatLoadedNothingDoesNotMarkItsFavouriteAsPlayed() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1), false)) {
            var two = List.of(RelayRig.radio(RelayRig.FAVOURITE, "Radio One", RelayRig.URI),
                RelayRig.radio(RelayRig.OTHER, "Radio Two", RelayRig.URI));
            relay.rig.states.favouritesLoaded(two);
            relay.rig.sonos.favouritesAre(new CallResult.Ok<>(two));
            relay.shows(1, TransportState.STOPPED, RelayUris.of(InetAddress.getLoopbackAddress(), 8791,
                RelayKey.of(RelayKeys.other().favouriteId(), RelayRig.URI)).orElseThrow());
            String before = relay.reported(1).favourite();
            relay.rig.sonos.failNext(Step.SET_URI, 1, new CallResult.Refused<>(Refusal.OTHER, 800, Step.SET_URI));

            reload(relay, new ReloadSpec.Target(RelayKeys.other().favouriteId(), "radio_two", RelayRig.URI, null),
                new ReloadSpec.Move(null, Set.of(TransportState.STOPPED), Set.of(TransportState.STOPPED), true));

            assertThat(results).containsExactly(ReloadSpec.Result.OWED);
            assertThat(relay.reported(1).favourite()).isEqualTo(before);
        }
    }
}
