package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Playing;
import org.gregochr.home.sonos.device.RelaySource;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.StationAddress;
import org.gregochr.home.sonos.relay.Verdict;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Gate;
import org.gregochr.home.sonos.testing.RampPump;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Learning a station and moving a room to the relay (docs/STEP-11.md 3.1 to 3.3, and the tests of section 8). */
class RelayMoveTest {

    @Test
    void aFavouriteThisServicePlayedIsLearnedFromTheSpeakerAndMovedToTheRelay() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.playsDirectly(1);

            relay.tick();
            relay.reportsBack(1);

            assertThat(relay.stations).hasSize(1);
            assertThat(relay.stations.get(0).address().url())
                .isEqualTo("https://stream.example.com/one?token=SECRET");
            assertThat(relay.loads()).containsExactly("load(1,relay,play)");
            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(relay.relayUri());
            assertThat(relay.reported(1).favourite()).isEqualTo(RelayRig.ALIAS);
            assertThat(relay.reported(1).toString()).doesNotContain("/radio/").doesNotContain("SECRET");
        }
    }

    @Test
    void aKnownStationIsPlayedThroughTheRelayFromTheStart() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.moved(1);
            relay.rig.sonos.clearCalls();

            relay.rig.runQueued(1, relay.spec());
            relay.reportsBack(1);

            assertThat(relay.rig.sonos.calls()).containsExactly("playFavourite(1,relay)", "play(1)");
            assertThat(relay.reported(1).favourite()).isEqualTo(RelayRig.ALIAS);
        }
    }

    @Test
    void noLockIsHeldWhileAStationIsWaitedFor() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            List<Boolean> free = new ArrayList<>();
            relay.onNewStation = station -> {
                station.onAwaitAudio(() -> free.add(relay.rig.locks.holdsNothing()));
                station.onAwaitVerdict(() -> free.add(relay.rig.locks.holdsNothing()));
            };
            relay.moved(1);

            relay.rig.runQueued(1, relay.spec());

            // The verdict, the wait before the move, and the wait before the next play.
            assertThat(free).containsExactly(true, true, true);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"pause", "play", "next", "ramp", "group", "member", "stream", "favourite"})
    void aCommandToTheGroupBetweenTheDecisionAndTheReloadMeansNothingIsSent(String command) throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.ramping(1, 2))) {
            // The move is decided as soon as the station is judged, and waits to be sent.
            relay.duringVerdict(() -> relay.judgeAtOnce = false);
            relay.playsDirectly(1);
            relay.tick();
            send(relay, command);
            relay.releaseJudges();
            relay.settle();

            assertThat(relay.loads()).isEmpty();
        }
    }

    private static void send(RelayRig relay, String command) {
        try {
            sendChecked(relay, command);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static void sendChecked(RelayRig relay, String command) throws Exception {
        String lounge = key(relay, 1);
        String member = key(relay, 2);
        switch (command) {
            case "pause" -> relay.commands.transport(lounge, TransportSpec.Action.PAUSE, "test");
            case "play" -> relay.commands.transport(lounge, TransportSpec.Action.PLAY, "test");
            case "next" -> relay.commands.transport(member, TransportSpec.Action.NEXT, "test");
            case "ramp" -> relay.commands.ramp(member, Bodies.json("""
                {"rampKey":"r1","curve":"linear","from":20,"to":0,"durationMs":1000}"""), "test");
            case "group" -> relay.commands.group(member, Bodies.json("{\"to\":\"%s\"}".formatted(lounge)), "test");
            case "member" -> relay.commands.ungroup(member, "test");
            case "stream" -> relay.commands.stream(member, Bodies.json("""
                {"url":"http://h.example.com/s","title":"A stream"}"""), "test");
            default -> relay.commands.favourite(member, "radio_two", null, "test");
        }
        relay.settle();
    }

    private static String key(RelayRig relay, int player) {
        return relay.rig.room(player).path().substring("rooms/".length());
    }

    @Test
    void aCommandAcceptedWhileTheReloadReadsTheSpeakerStopsTheSend() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.duringVerdict(() -> relay.judgeAtOnce = false);
            relay.playsDirectly(1);
            relay.tick();
            // The reload's own direct read waits here, with the coordinator's lock held.
            Gate read = relay.rig.sonos.hold(Step.TRANSPORT_INFO, 1);
            relay.judges.forEach(judge -> new Thread(judge).start());
            read.awaitEntered();

            relay.commands.transport(key(relay, 1), TransportSpec.Action.PAUSE, "test");
            read.release();
            relay.settle();

            assertThat(relay.loads()).isEmpty();
            assertThat(relay.reloads()).hasSize(1);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"paused", "other media", "regrouped"})
    void theDirectReadUnderTheLockStopsTheSendWhenTheSpeakerHasMovedOnUnheard(String change) throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1, 2))) {
            relay.duringVerdict(() -> relay.judgeAtOnce = false);
            relay.playsDirectly(1);
            relay.tick();
            // Done in the Sonos app, and no event has arrived.
            switch (change) {
                case "paused" -> relay.rig.sonos.transportOf(1, TransportState.PAUSED);
                case "other media" -> relay.rig.sonos.loadedOf(1, RelayRig.OTHER_URI, RelayRig.OTHER_TRACK);
                default -> relay.rig.sonos.readsAnswer(new CallResult.Ok<>(Topologies.groups(2, new int[] {2, 1})));
            }

            relay.releaseJudges();
            relay.settle();

            assertThat(relay.reloads()).hasSize(1);
            assertThat(relay.loads()).isEmpty();
        }
    }

    @Test
    void aRegroupSeenByTheLinkStopsTheSend() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1, 2))) {
            relay.duringVerdict(() -> relay.judgeAtOnce = false);
            relay.playsDirectly(1);
            relay.tick();
            relay.rig.sonos.publish(Topologies.grouped(2, 1, 2));

            relay.releaseJudges();
            relay.settle();

            assertThat(relay.loads()).isEmpty();
        }
    }

    @Test
    void aFavouriteStartedStraightAfterAnotherNeverLearnsTheOthersAddress() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.playsDirectly(1);
            // The events still show the first favourite; the speaker is already on the second.
            relay.rig.sonos.loadedOf(1, RelayRig.OTHER_URI, RelayRig.OTHER_TRACK);

            relay.tick();

            assertThat(relay.stations).isEmpty();
            assertThat(relay.loads()).isEmpty();
        }
    }

    @Test
    void aStationStartedInTheSonosAppIsLearnedButNotMoved() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.listed();
            relay.rig.sonos.loadedOf(1, RelayRig.URI, RelayRig.TRACK);
            relay.shows(1, TransportState.PLAYING, RelayRig.URI);

            relay.tick();

            assertThat(relay.stations).hasSize(1);
            assertThat(relay.loads()).isEmpty();
        }
    }

    @Test
    void aVerdictThatDidNotComeIsTriedAgainLaterAndAnUnsuitableStationNot() throws Exception {
        for (Verdict verdict : List.of(Verdict.PENDING, Verdict.UNSUITABLE)) {
            try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
                relay.onNewStation = station -> station.verdict = verdict;
                relay.playsDirectly(1);
                relay.tick();
                relay.advance(Duration.ofMinutes(5).plusSeconds(1));

                relay.tick();

                assertThat(relay.stations).hasSize(verdict == Verdict.PENDING ? 2 : 1);
                assertThat(relay.loads()).isEmpty();
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"unsuitable", "unknown", "no audio", "switched off"})
    void aStationThatCannotBeRelayedPlaysWithTheSameCallsInTheSameOrder(String why) throws Exception {
        List<String> today;
        try (SonosRig plain = SonosRig.of(1, 2)) {
            plain.runQueued(1, new FavouriteSpec(RelayRig.ALIAS, RelayRig.id(), List.of("room_2"), 20));
            today = plain.sonos.calls();
        }
        try (RelayRig relay = new RelayRig(SonosRig.of(1, 2))) {
            if (!"unknown".equals(why)) {
                relay.onNewStation = station -> {
                    station.verdict = "unsuitable".equals(why) ? Verdict.UNSUITABLE : Verdict.SUITABLE;
                };
                relay.judgeAtOnce = !"no audio".equals(why) && !"switched off".equals(why);
                relay.playsDirectly(1);
                relay.tick();
                relay.releaseJudges();
            }
            if ("no audio".equals(why)) {
                relay.stations.get(0).audio = false;
            }
            if ("switched off".equals(why)) {
                relay.plays.close(Duration.ZERO);
            }
            relay.rig.sonos.clearCalls();

            relay.rig.runQueued(1, new FavouriteSpec(RelayRig.ALIAS, RelayRig.id(), List.of("room_2"), 20));

            assertThat(relay.rig.sonos.calls()).containsExactlyElementsOf(today);
        }
    }

    @Test
    void aStreamIsNeverRelayedOrLearnedEvenWithTheFavouritesAddress() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.moved(1);
            relay.rig.sonos.clearCalls();
            var target = StreamUrls.target("http://stream.example.com/one", "Radio One");

            relay.rig.runQueued(1, new StreamSpec(target, null, null));
            relay.shows(1, TransportState.PLAYING, target.uri());
            relay.tick();

            assertThat(relay.rig.sonos.calls()).containsExactly("playStream(1,Radio One)");
            assertThat(relay.stations).hasSize(1);
        }
    }

    @Test
    void aReloadToTheRelayWaitsForARampOverTheGroupAndGoesWhenItEnds() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.ramping(1, 2))) {
            ramping(relay);

            relay.tick();
            assertThat(relay.stations).hasSize(1);
            assertThat(relay.loads()).isEmpty();
            assertThat(relay.reloads()).isEmpty();

            RampPump.advance(relay.rig, 2, 8);
            Eventually.await("the ramp to end", () -> relay.rig.queues.ledger().ramp(relay.rig.room(2)).isEmpty());
            relay.advance(Duration.ofSeconds(10));
            relay.tick();

            assertThat(relay.loads()).containsExactly("load(1,relay,play)");
        }
    }

    @Test
    void aRampCarriesOnThroughAReloadToTheStationAndTheStopItCauses() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.ramping(1, 2))) {
            relay.moved(1);
            CommandId ramp = ramping(relay);
            RampPump.advance(relay.rig, 2, 1);
            relay.stations.get(0).silence = Duration.ofSeconds(11);
            Gate load = relay.rig.sonos.hold(Step.PLAY, 1);
            relay.supervisor.tick();
            load.awaitEntered();

            // What the speaker says while it is being reloaded.
            int judged = relay.rig.judged();
            relay.rig.sonos.report(1, Bodies.transport(TransportState.STOPPED));
            Eventually.await("the watch to see the stop", () -> relay.rig.judged() > judged);
            load.release();
            relay.settle();
            relay.rig.sonos.report(1, Bodies.transport(TransportState.PLAYING));
            RampPump.advance(relay.rig, 2, 8);

            assertThat(relay.loads()).containsExactly("load(1,relay,play)", "load(1,own,play)");
            assertThat(relay.rig.await(ramp).outcome()).isInstanceOf(Outcome.Succeeded.class);
            assertThat(relay.rig.sonos.volumeNow(2)).isEqualTo(20);
        }
    }

    @Test
    void aStopMoreThanTenSecondsIntoTheReloadsCallsIsStillTheReloadsOwn() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.ramping(1, 2))) {
            relay.moved(1);
            CommandId ramp = ramping(relay, 20_000);
            RampPump.advance(relay.rig, 2, 1);
            relay.stations.get(0).silence = Duration.ofSeconds(11);
            Gate load = relay.rig.sonos.hold(Step.PLAY, 1);
            relay.supervisor.tick();
            load.awaitEntered();

            // The calls have taken their time, and only now does the speaker say it stopped.
            relay.advance(Duration.ofSeconds(11));
            int judged = relay.rig.judged();
            relay.rig.sonos.report(1, Bodies.transport(TransportState.STOPPED));
            Eventually.await("the watch to see the stop", () -> relay.rig.judged() > judged);
            load.release();
            relay.settle();
            relay.rig.sonos.report(1, Bodies.transport(TransportState.PLAYING));
            RampPump.advance(relay.rig, 2, 20);

            assertThat(relay.rig.await(ramp).outcome()).isInstanceOf(Outcome.Succeeded.class);
            assertThat(relay.rig.sonos.volumeNow(2)).isEqualTo(20);
        }
    }

    @Test
    void aReloadStillRunningAfterThirtySecondsHasNoSecondOneQueuedBehindIt() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.moved(1);
            relay.rig.sonos.clearCalls();
            relay.stations.get(0).silence = Duration.ofSeconds(11);
            Gate load = relay.rig.sonos.hold(Step.PLAY, 1);
            relay.supervisor.tick();
            load.awaitEntered();
            int reloads = relay.reloads().size();

            relay.advance(Duration.ofSeconds(31));
            relay.supervisor.tick();
            load.release();
            relay.settle();

            // The one that was running, and nothing behind it.
            assertThat(relay.reloads()).hasSize(reloads + 1);
            assertThat(relay.loads()).containsExactly("load(1,own,play)");
        }
    }

    @Test
    void aSendThatThrowsStillLimitsHowLongAStopIsTakenForTheReloadsOwn() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.ramping(1, 2))) {
            relay.moved(1);
            CommandId ramp = ramping(relay, 60_000);
            RampPump.advance(relay.rig, 2, 1);
            relay.stations.get(0).silence = Duration.ofSeconds(11);
            relay.rig.sonos.onCall(call -> {
                if (call.startsWith("load(1")) {
                    throw new IllegalStateException("a fault in a send");
                }
            });
            relay.tick();
            relay.rig.sonos.onCall(call -> { });
            relay.stations.get(0).silence = Duration.ZERO;

            relay.advance(ReloadWindows.LONGEST);
            relay.rig.sonos.report(1, Bodies.transport(TransportState.STOPPED));

            assertThat(relay.rig.await(ramp).outcome()).isNotNull().isNotInstanceOf(Outcome.Succeeded.class);
        }
    }

    /** Ramps the second room of the group from 40 to 20 over 5 s, and waits until the ramp is installed. */
    private static CommandId ramping(RelayRig relay) throws Exception {
        return ramping(relay, 5_000);
    }

    private static CommandId ramping(RelayRig relay, int millis) throws Exception {
        if (relay.loads().isEmpty()) {
            relay.playsDirectly(1);
        }
        relay.rig.sonos.volumeOf(2, 40);
        relay.rig.sonos.report(2, Bodies.volume(40));
        CommandId ramp = relay.commands.ramp(key(relay, 2), Bodies.json("""
            {"rampKey":"r1","curve":"linear","from":40,"to":20,"durationMs":%d}""".formatted(millis)), "test");
        Eventually.await("the ramp to be installed",
            () -> relay.rig.queues.ledger().ramp(relay.rig.room(2)).isPresent());
        return ramp;
    }

    @Test
    void noAddressReachesAStateOrAProblem() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.playsDirectly(1);
            relay.rig.sonos.failNext(Step.PLAY, 1, new CallResult.TimedOut<>(Step.PLAY));

            relay.tick();

            assertThat(relay.reloads()).hasSize(1);
            assertThat(relay.reloads().toString()).doesNotContain("SECRET").doesNotContain("/radio/")
                .doesNotContain("sid=254");
            assertThat(relay.rig.store.get(relay.rig.room(1)).toString()).doesNotContain("SECRET")
                .doesNotContain("/radio/");
            assertThat(relay.directory.toString()).doesNotContain("SECRET");
        }
    }

    @Test
    void theAddressIsNotShownByAnythingThatHoldsIt() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.moved(1);
            var known = relay.directory.offer(RelayRig.id()).orElseThrow();

            assertThat(List.of(known.toString(),
                new RelaySource(RelayRig.URI, known.relayUri()).toString(),
                new Playing(TransportState.PLAYING, RelayRig.URI, RelayRig.TRACK).toString(),
                new ReloadSpec.Target("a", RelayRig.ALIAS, RelayRig.URI, null).toString(),
                new StationAddress(RelayRig.TRACK.substring("aac://".length())).toString(),
                relay.plays.rooms().of(FakeIds.player(1)).intent.toString()))
                .allSatisfy(text -> assertThat(text).doesNotContain("SECRET").doesNotContain("/radio/")
                    .doesNotContain("sid=254"));
        }
    }
}
