package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.sonos.room.StationIds;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.FavouriteIds;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.EndReason;
import org.gregochr.home.sonos.relay.Ending;
import org.gregochr.home.sonos.relay.Verdict;
import org.gregochr.home.sonos.testing.FakeStation;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** What the relay takes from a speaker's reports, when it ticks and what a play tells the state. */
class RelaySeenDecisionTest {

    private static final PlayerId ONE = RelayScript.player(1);

    private static void report(RelayRig relay, TransportState transport, String media) {
        relay.supervisor.listener().playerReport(ONE, new PlayerReport(transport, media, SourceKind.RADIO, null,
            null, null, TrackState.ABSENT, null, null, null));
    }

    private static RelayRoom room(RelayRig relay) {
        return relay.plays.rooms().of(ONE);
    }

    @ParameterizedTest
    @CsvSource({"true, true, false", "true, false, true", "false, false, false"})
    void onlyAFirstReportOfARelayAddressThisServiceDidNotGiveIsLeftOver(boolean relayAddress, boolean given,
                                                                       boolean leftOver) {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            if (relayAddress) {
                room(relay).intent = new RelayRoom.Intent(RelayRig.id(), relay.relayUri(), given, false);
            }

            report(relay, null, relayAddress ? relay.relayUri() : RelayRig.URI);

            assertThat(room(relay).leftOver).isEqualTo(leftOver);
        }
    }

    @Test
    void aLaterReportOfARelayAddressIsNotLeftOverAndAnotherSourceEndsBeingOne() {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            report(relay, null, RelayRig.URI);
            report(relay, null, relay.relayUri());
            assertThat(room(relay).leftOver).isFalse();
            room(relay).leftOver = true;

            report(relay, null, RelayRig.URI);

            assertThat(room(relay).leftOver).isFalse();
        }
    }

    @Test
    void aReportThatSaysNothingLeavesWhatWasKnownAndTheFirstStateStaysTheFirst() {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            report(relay, TransportState.STOPPED, RelayRig.URI);
            report(relay, TransportState.PLAYING, null);
            report(relay, null, null);

            assertThat(room(relay).media).isEqualTo(RelayRig.URI);
            assertThat(room(relay).transport).isEqualTo(TransportState.PLAYING);
            assertThat(room(relay).firstTransport).isEqualTo(TransportState.STOPPED);
        }
    }

    @Test
    void whatTheSpeakerIsLoadedWithEndsThePlayThatWasSeenThere() {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            room(relay).intent = new RelayRoom.Intent(RelayRig.id(), RelayRig.URI, false, false);
            report(relay, null, RelayRig.URI);

            report(relay, null, RelayRig.OTHER_URI);

            assertThat(room(relay).intent).isNull();
        }
    }

    @ParameterizedTest
    @CsvSource({
        "PLAYING, TRANSITIONING, rebuffered",
        "PLAYING, STOPPED, stopped",
        "TRANSITIONING, STOPPED, stopped",
        "PLAYING, PLAYING, ",
        "TRANSITIONING, TRANSITIONING, ",
        "TRANSITIONING, PLAYING, ",
        "PAUSED, STOPPED, ",
        ", STOPPED, "
    })
    void aRebufferAndAStopOfARelayedRoomAreLoggedAndNothingElse(TransportState before, TransportState now,
                                                                String said) {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            room(relay).media = relay.relayUri();
            room(relay).transport = before;
            try (LogCapture log = new LogCapture(RelayObserver.class)) {
                report(relay, now, null);

                if (said == null) {
                    assertThat(log.messages()).isEmpty();
                } else {
                    assertThat(log.messages()).singleElement().asString().contains(said);
                }
            }
        }
    }

    @Test
    void theStopOfARoomNamesHowItsOwnLastConnectionEnded() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.directory.learn(RelayRig.id(), RelayRig.URI, TrackAddress.of(RelayRig.TRACK).orElseThrow());
            InetAddress speaker = relay.rig.sonos.topology().orElseThrow().player(ONE).orElseThrow().address()
                .getAddress();
            FakeStation station = relay.stations.get(0);
            station.endings = List.of(new Ending(speaker, EndReason.NO_AUDIO, 1),
                new Ending(speaker, EndReason.WRITE_STUCK, 2),
                new Ending(InetAddress.getByName("192.0.2.9"), EndReason.SHUTDOWN, 3));
            room(relay).media = relay.relayUri();
            room(relay).transport = TransportState.PLAYING;
            try (LogCapture log = new LogCapture(RelayObserver.class)) {
                report(relay, TransportState.STOPPED, null);

                assertThat(log.messages()).singleElement().asString().endsWith("connection=WRITE_STUCK");
            }
        }
    }

    @Test
    void aSecondTickIsRefusedCleanlyAndTheNextOneRuns() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.playsDirectly(1);
            List<Throwable> thrown = new ArrayList<>();
            Thread second = new Thread(relay.supervisor::tick);
            second.setUncaughtExceptionHandler((thread, fault) -> thrown.add(fault));
            relay.onNewStation = station -> station.onAwaitVerdict(() -> {
                second.start();
                join(second);
            });
            relay.tick();
            relay.reportsBack(1);
            assertThat(thrown).isEmpty();
            relay.rig.sonos.clearCalls();
            relay.stations.get(0).verdict = Verdict.UNSUITABLE;
            Thread later = new Thread(relay.supervisor::tick);

            later.start();
            join(later);
            relay.settle();

            assertThat(relay.loads()).containsExactly("load(1,own,play)");
        }
    }

    private static void join(Thread thread) {
        try {
            thread.join();
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void afterTheHandBackATickDoesNothingMore() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.listed();
            relay.supervisor.giveBack(Duration.ZERO);
            relay.settle();
            relay.shows(1, TransportState.STOPPED, relay.relayUri());
            room(relay).leftOver = true;
            relay.rig.sonos.clearCalls();

            relay.tick();

            assertThat(relay.loads()).isEmpty();
        }
    }

    @Test
    void aPlayOnAMemberAsksAboutItsCoordinator() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1, 2))) {
            relay.moved(1);
            relay.rig.sonos.publish(Topologies.grouped(2, 1, 2));
            room(relay).reloaded();
            room(relay).reloaded();
            relay.rig.sonos.clearCalls();
            relay.rig.sonos.favouritePlayIs(new CallResult.Ok<>(FavouritePlay.played(RelayRig.URI)));

            relay.rig.runQueued(2, relay.spec());

            assertThat(relay.rig.sonos.calls()).noneMatch(call -> call.contains("relay"));
        }
    }

    @Test
    void aPlayThroughTheRelayStaysNamedWhenItsFavouriteLeavesTheList() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.listed();
            relay.directory.judged(StationIds.of(RelayRig.id(), null), relay.directory.learn(RelayRig.id(),
                RelayRig.URI,
                TrackAddress.of(RelayRig.TRACK).orElseThrow()), Verdict.SUITABLE);
            relay.rig.sonos.favouritePlayIs(new CallResult.Ok<>(FavouritePlay.played(RelayRig.URI)));
            relay.rig.runQueued(1, relay.spec());
            relay.reportsBack(1);
            String named = relay.reported(1).mediaKey();

            relay.rig.states.favouritesLoaded(List.of());

            assertThat(relay.reported(1).mediaKey()).isEqualTo(named);
        }
    }

    @Test
    void whatTheRelayIsFoundToHoldIsPublishedAtOnce() {
        try (RelayRig relay = new RelayRig(SonosRig.of(1), true, false)) {
            relay.shows(1, TransportState.PLAYING, relay.relayUri());
            String unknown = relay.reported(1).mediaKey();

            relay.rig.states.relayHolds(RelayRig.id(), RelayRig.URI);

            assertThat(relay.reported(1).mediaKey()).isNotEqualTo(unknown);
        }
    }

    @Test
    void anAddressOfTheRelayIsNamedByTheListedFavourite() {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.shows(1, TransportState.PLAYING, RelayRig.OTHER_URI);
            String direct = relay.reported(1).mediaKey();

            relay.shows(1, TransportState.PLAYING, relay.relayUri().replace(RelayRig.id(),
                FavouriteIds.of(RelayRig.OTHER)));

            assertThat(relay.reported(1).mediaKey()).isEqualTo(direct);
        }
    }
}
