package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.testing.Outcomes.problem;

import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.Reason;
import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.room.RoomState;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Playing a favourite or a stream, with and without members and a volume (docs/PLAN.md sections 5.4a to 5.6). */
class ExecutorPlayTest {

    private static final String FAVOURITE = "FV:2/1";

    private static FavouriteSpec favourite(List<String> members, Integer volume) {
        return new FavouriteSpec("fav_a", FAVOURITE, members, volume);
    }

    private static List<String> withoutRefreshes(SonosRig rig) {
        return rig.sonos.calls().stream().filter(call -> !call.startsWith("refresh(")).toList();
    }

    private static PlayerReport playing(String uri) {
        return new PlayerReport(null, uri, SourceKind.RADIO, null, null, null, TrackState.ABSENT, null, null, null);
    }

    private static void named(Problem problem) {
        assertThat(problem.extensions()).containsEntry("room", "room_1").containsEntry("favourite", "fav_a");
    }

    private static RoomState reported(SonosRig rig, int number) {
        return (RoomState) rig.store.get(rig.room(number)).reported();
    }

    @Test
    void aPlainFavouriteIsPlayedOnTheCoordinatorOfTheRoomsGroupWithNoReadFirst() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            Outcome outcome = rig.run(2, favourite(null, null));

            assertThat(outcome).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(rig.sonos.calls()).containsExactly("playFavourite(1)");
        }
    }

    @Test
    void theRoomsStateNamesTheFavouriteOnlyWhileTheCoordinatorStillPlaysIt() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            rig.states.favouritesLoaded(List.of(new Favourite(FAVOURITE, "Fav A", FavouriteType.INSTANT_PLAY,
                "x-test:fv", "<DIDL/>", "object.item.audioItem.audioBroadcast")));
            rig.run(2, favourite(null, null));

            rig.sonos.report(1, playing("x-test:fv"));
            assertThat(reported(rig, 2).favourite()).isEqualTo("fav_a");
            assertThat(reported(rig, 1).streamTitle()).isNull();

            rig.sonos.report(1, playing("x-test:other"));
            assertThat(reported(rig, 2).favourite()).isNull();
        }
    }

    @Test
    void aStreamIsPlayedAndItsTitleIsInStateButItsUriIsNot() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            var target = StreamUrls.target("http://h.example.com/secret-token", "Radio One");

            Outcome outcome = rig.run(1, new StreamSpec(target, null, null));
            rig.sonos.report(1, playing(target.uri()));

            assertThat(outcome).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(rig.sonos.calls()).containsExactly("playStream(1,Radio One)");
            assertThat(rig.sonos.streams()).containsExactly(target);
            assertThat(reported(rig, 1).streamTitle()).isEqualTo("Radio One");
            assertThat(reported(rig, 1).toString()).doesNotContain("secret-token");
        }
    }

    @Test
    void membersAndAVolumeAreWrittenInTheDocumentedOrderBeforeAudioStarts() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2, 3)) {
            Outcome outcome = rig.runQueued(1, favourite(List.of("room_3", "room_2"), 30));

            assertThat(outcome).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(withoutRefreshes(rig)).containsExactly("readTopology(1)", "setVolume(1,30)",
                "setVolume(2,30)", "setVolume(3,30)", "join(2,1)", "join(3,1)", "readTopology(1)",
                "playFavourite(1)");
            assertThat(reported(rig, 3).coordinator()).isEqualTo("room_1");
            assertThat(reported(rig, 2).members()).containsExactly("room_1", "room_2", "room_3");
        }
    }

    @Test
    void aVolumeIsCappedPerRoomAndTheVolumesAreReadAgainAfterwards() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            rig.runQueued(1, favourite(List.of("room_2"), 90));

            assertThat(rig.sonos.calls()).contains("setVolume(1,60)", "setVolume(2,60)",
                "refresh(1,RENDERING_CONTROL)", "refresh(2,RENDERING_CONTROL)");
        }
    }

    @Test
    void aVolumeWithNoMembersKeepsTheCurrentGroupAndSetsEveryRoomOfIt() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            rig.runQueued(2, favourite(null, 25));

            assertThat(withoutRefreshes(rig)).containsExactly("readTopology(2)", "setVolume(1,25)",
                "setVolume(2,25)", "playFavourite(1)");
        }
    }

    @Test
    void aFixedVolumeRoomIsSkippedWhenTheVolumeIsSet() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            rig.sonos.report(2, Bodies.fixed(true));

            rig.runQueued(1, favourite(null, 25));

            assertThat(rig.sonos.calls()).contains("setVolume(1,25)").doesNotContain("setVolume(2,25)");
        }
    }

    @Test
    void aMemberThatCoordinatedAnotherGroupLeavesItByJoining() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2, 3)) {
            rig.sonos.publish(Topologies.groups(2, new int[] {1}, new int[] {2, 3}));

            rig.run(1, favourite(List.of("room_2"), null));

            assertThat(rig.sonos.calls()).containsExactly("readTopology(1)", "join(2,1)", "readTopology(1)",
                "playFavourite(1)");
            assertThat(reported(rig, 3).coordinator()).isEqualTo("room_3");
        }
    }

    @Test
    void membersNotListedLeaveBeforeAnyoneJoins() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2, 3)) {
            rig.run(1, favourite(List.of("room_2"), null));

            assertThat(rig.sonos.calls()).containsExactly("readTopology(1)", "leave(3)", "readTopology(1)",
                "playFavourite(1)");
        }
    }

    @Test
    void aRoomThatIsNotItsGroupsCoordinatorLeavesFirstAndThenBecomesOne() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            rig.run(2, favourite(List.of("room_1"), null));

            assertThat(rig.sonos.calls()).containsExactly("readTopology(2)", "leave(2)", "join(1,2)",
                "readTopology(2)", "playFavourite(2)");
        }
    }

    @Test
    void aMemberThatIsAlreadyInTheGroupIsNotJoinedAgain() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            rig.run(1, favourite(List.of("room_2"), null));

            assertThat(rig.sonos.calls()).containsExactly("readTopology(1)", "readTopology(1)", "playFavourite(1)");
        }
    }

    @Test
    void aFailedJoinNamesTheRoomAndPlaysNothing() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2, 3)) {
            rig.sonos.failNext(Step.JOIN, 3, new CallResult.TimedOut<>(Step.JOIN, true));

            Problem problem = problem(rig.run(1, favourite(List.of("room_2", "room_3"), null)));
            named(problem);

            assertThat(problem.type()).isEqualTo(ProblemType.DEVICE_TIMEOUT);
            assertThat(problem.extensions()).containsEntry("failedStep", "group/room_3");
            assertThat(rig.sonos.calls()).contains("join(2,1)").doesNotContain("playFavourite(1)");
        }
    }

    @Test
    void aFailedLeaveNamesTheRoom() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2, 3)) {
            rig.sonos.failNext(Step.LEAVE, 3, new CallResult.TimedOut<>(Step.LEAVE, true));

            Problem problem = problem(rig.run(1, favourite(List.of("room_2"), null)));
            named(problem);

            assertThat(problem.extensions()).containsEntry("failedStep", "group/room_3");
        }
    }

    @Test
    void aFailedVolumeNamesTheRoomAndNothingIsRegroupedOrPlayed() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            rig.sonos.failNext(Step.SET_VOLUME, 2, new CallResult.TimedOut<>(Step.SET_VOLUME, true));

            Problem problem = problem(rig.runQueued(1, favourite(List.of("room_2"), 30)));
            named(problem);

            assertThat(problem.extensions()).containsEntry("failedStep", "volume/room_2");
            assertThat(rig.sonos.calls()).doesNotContain("join(2,1)", "playFavourite(1)");
        }
    }

    @Test
    void aRegroupThatNeverSettlesIsAMismatchAndNothingIsPlayed() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            rig.sonos.regroupsApply(false);

            Problem problem = problem(rig.run(1, favourite(List.of("room_2"), null)));
            named(problem);

            assertThat(problem.extensions()).containsEntry("reason", "regroup-mismatch");
            assertThat(rig.sonos.calls()).doesNotContain("playFavourite(1)");
        }
    }

    @Test
    void aFailedFirstReadOfAWritingPlayIsTheOutcome() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            rig.sonos.failNext(Step.READ_TOPOLOGY, 1, new CallResult.Unreachable<>(Reason.NO_ROUTE,
                Step.READ_TOPOLOGY));

            Problem problem = problem(rig.run(1, favourite(List.of("room_2"), null)));
            named(problem);

            assertThat(problem.type()).isEqualTo(ProblemType.DEVICE_OFFLINE);
        }
    }

    @Test
    void aMemberThatHasLeftTheHouseholdIsNamed() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            rig.sonos.setTopology(Topologies.of(2, 1));

            Problem problem = problem(rig.run(1, favourite(List.of("room_2"), null)));
            named(problem);

            assertThat(problem.type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
            assertThat(problem.extensions()).containsEntry("failedStep", "member");
        }
    }

    @Test
    void aRoomThatHasLeftTheTopologyIsGoneWhetherOrNotThePlayWrites() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            rig.sonos.setTopology(Topologies.of(2, 2));

            Problem reading = problem(rig.run(1, favourite(null, null)));
            Problem writing = problem(rig.runQueued(1, favourite(null, 20)));

            assertThat(reading.type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
            assertThat(writing.type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
            named(reading);
            named(writing);
        }
    }

    @Test
    void aJoinThatTakesSixSecondsOfManualTimeIsFollowedByThePlay() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            rig.sonos.onCall(call -> {
                if (call.equals("join(2,1)")) {
                    rig.clock.advance(Duration.ofSeconds(6));
                }
            });

            Outcome outcome = rig.run(1, favourite(List.of("room_2"), null));

            assertThat(outcome).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(rig.sonos.calls()).endsWith("playFavourite(1)");
        }
    }

    @Test
    void aQueuedSetVolumeOnAMemberIsSupersededByThePlaysVolume() throws Exception {
        try (SonosRig rig = SonosRig.planning(1, 2)) {
            CommandId queued = rig.commands.setVolume("room_2", Bodies.value(10), SonosRig.CLIENT);

            rig.runEnqueued(1, favourite(List.of("room_2"), 30));

            assertThat(rig.queues.outcomes().find(queued).orElseThrow().outcome())
                .isInstanceOf(Outcome.Superseded.class);
            assertThat(rig.sonos.calls()).doesNotContain("setVolume(2,10)");
        }
    }

    @Test
    void aRefusedPlayIsTriedOnceMoreOnTheCoordinatorAFreshReadFinds() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            rig.sonos.failNext(Step.PLAY, 1, new CallResult.Refused<>(Refusal.NOT_COORDINATOR_OR_UNPLAYABLE, 800,
                Step.PLAY));
            rig.sonos.onCall(call -> {
                if (call.equals("playFavourite(1)")) {
                    rig.sonos.setTopology(Topologies.grouped(9, 2, 1));
                }
            });

            Outcome outcome = rig.run(2, favourite(null, null));

            assertThat(outcome).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(rig.sonos.calls()).containsExactly("playFavourite(1)", "readTopology(2)", "playFavourite(2)");
        }
    }

    @Test
    void aRefusedStreamIsRetriedToo() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            rig.sonos.failNext(Step.PLAY, 1, new CallResult.Refused<>(Refusal.NOT_AVAILABLE_NOW, 701, Step.PLAY));
            rig.sonos.onCall(call -> {
                if (call.startsWith("playStream(1")) {
                    rig.sonos.setTopology(Topologies.grouped(9, 2, 1));
                }
            });

            Outcome outcome = rig.run(2, new StreamSpec(StreamUrls.target("https://h.example.com/a", "T"), null,
                null));

            assertThat(outcome).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(rig.sonos.calls()).containsExactly("playStream(1,T)", "readTopology(2)", "playStream(2,T)");
        }
    }

    @Test
    void aRefusedPlayWhoseCoordinatorHasNotMovedIsNotRetried() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            rig.sonos.failNext(Step.PLAY, 1, new CallResult.Refused<>(Refusal.NOT_AVAILABLE_NOW, 701, Step.PLAY));

            Problem problem = problem(rig.run(2, favourite(null, null)));

            assertThat(problem.extensions()).containsEntry("reason", "not-available");
            assertThat(rig.sonos.calls()).containsExactly("playFavourite(1)", "readTopology(2)");
        }
    }

    @Test
    void aRefusedPlayWhoseRereadFailsIsNotRetried() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            rig.sonos.failNext(Step.PLAY, 1, new CallResult.Refused<>(Refusal.NOT_AVAILABLE_NOW, 701, Step.PLAY));
            rig.sonos.failNext(Step.READ_TOPOLOGY, 2, new CallResult.TimedOut<>(Step.READ_TOPOLOGY, true));

            Problem problem = problem(rig.run(2, favourite(null, null)));

            assertThat(problem.extensions()).containsEntry("reason", "not-available");
        }
    }

    static Stream<Arguments> failures() {
        return Stream.of(
            Arguments.of(new CallResult.Refused<FavouritePlay>(Refusal.NOT_AVAILABLE_NOW, 701, Step.PLAY),
                ProblemType.CONFLICT, "not-available", "play"),
            Arguments.of(new CallResult.Refused<FavouritePlay>(Refusal.UNPLAYABLE, 714, Step.PLAY),
                ProblemType.CONFLICT, "unplayable", "play"),
            Arguments.of(new CallResult.Refused<FavouritePlay>(Refusal.NOT_COORDINATOR_OR_UNPLAYABLE, 800,
                Step.SET_URI), ProblemType.CONFLICT, "unplayable", "set-uri"),
            Arguments.of(new CallResult.Refused<FavouritePlay>(Refusal.NOT_COORDINATOR_OR_UNPLAYABLE, 800,
                Step.ADD_TO_QUEUE), ProblemType.CONFLICT, "unplayable", "add-to-queue"),
            Arguments.of(new CallResult.Refused<FavouritePlay>(Refusal.NOT_COORDINATOR_OR_UNPLAYABLE, 800,
                Step.SEEK), ProblemType.CONFLICT, "not-available", "seek"),
            Arguments.of(new CallResult.Refused<FavouritePlay>(Refusal.INVALID_ARGS, 402, Step.SET_URI),
                ProblemType.DEVICE_ERROR, null, "set-uri"),
            Arguments.of(new CallResult.Unreachable<FavouritePlay>(Reason.CONNECT_REFUSED, Step.SET_URI),
                ProblemType.DEVICE_OFFLINE, "connect-refused", "set-uri"),
            Arguments.of(new CallResult.TimedOut<FavouritePlay>(Step.ADD_TO_QUEUE, true),
                ProblemType.DEVICE_TIMEOUT, null, "add-to-queue"),
            Arguments.of(new CallResult.ApiDisabled<FavouritePlay>(Step.BROWSE), ProblemType.API_DISABLED, null,
                "browse"));
    }

    @ParameterizedTest
    @MethodSource("failures")
    void aFavouritesFailureNamesTheStepTheRoomAndTheFavourite(CallResult<FavouritePlay> failure, ProblemType type,
                                                              String reason, String failedStep) throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.favouritePlayIs(failure);

            Problem problem = problem(rig.run(1, favourite(null, null)));

            assertThat(problem.type()).isEqualTo(type);
            assertThat(problem.extensions()).containsEntry("failedStep", failedStep)
                .containsEntry("room", "room_1").containsEntry("favourite", "fav_a");
            if (reason != null) {
                assertThat(problem.extensions()).containsEntry("reason", reason);
            }
        }
    }

    @Test
    void aStreamsFailureNamesTheRoomButNoFavourite() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.failNext(Step.PLAY, 1, new CallResult.Refused<>(Refusal.UNPLAYABLE, 714, Step.PLAY));

            Problem problem = problem(rig.run(1, new StreamSpec(StreamUrls.target("http://h.example.com/a", "T"),
                null, null)));

            assertThat(problem.extensions()).containsEntry("reason", "unplayable").containsEntry("room", "room_1")
                .doesNotContainKey("favourite");
        }
    }

    @Test
    void aStreamsWritePhaseFailureNamesTheRoomToo() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            rig.sonos.failNext(Step.JOIN, 2, new CallResult.TimedOut<>(Step.JOIN, true));

            Problem problem = problem(rig.run(1, new StreamSpec(StreamUrls.target("http://h.example.com/a", "T"),
                List.of("room_2"), null)));

            assertThat(problem.extensions()).containsEntry("failedStep", "group/room_2")
                .containsEntry("room", "room_1").doesNotContainKey("favourite");
        }
    }

    @Test
    void aFavouriteThatIsNoLongerListedIsGoneAndTheListIsReadAgain() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.favouritePlayIs(new CallResult.Ok<>(new FavouritePlay(FavouritePlay.Kind.GONE, null)));

            Problem problem = problem(rig.run(1, favourite(null, null)));

            assertThat(problem.type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
            assertThat(problem.extensions()).containsEntry("failedStep", "browse")
                .containsEntry("favourite", "fav_a");
            assertThat(rig.refreshCount()).isEqualTo(1);
        }
    }

    @Test
    void aFavouriteWithNothingToPlayIsAConflictAndNothingWasSent() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.favouritePlayIs(new CallResult.Ok<>(new FavouritePlay(FavouritePlay.Kind.NO_PLAYABLE_URI,
                null)));

            Problem problem = problem(rig.run(1, favourite(null, null)));

            assertThat(problem.type()).isEqualTo(ProblemType.CONFLICT);
            assertThat(problem.extensions()).containsEntry("reason", "no-playable-uri")
                .containsEntry("failedStep", "play");
            assertThat(rig.refreshCount()).isEqualTo(0);
        }
    }

    @Test
    void aRoomPlayingFromAirPlayIsSentTheCommandAndARefusalIsAConflict() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.report(1, new PlayerReport(null, "x-sonos-vli:abc:airplay", SourceKind.AIRPLAY, null, null,
                null, TrackState.ABSENT, null, null, null));

            Outcome played = rig.run(1, favourite(null, null));
            rig.sonos.favouritePlayIs(new CallResult.Refused<>(Refusal.NOT_AVAILABLE_NOW, 701, Step.PLAY));
            Problem refused = problem(rig.run(1, favourite(null, null)));

            assertThat(played).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(rig.sonos.calls()).contains("playFavourite(1)");
            assertThat(refused.type()).isEqualTo(ProblemType.CONFLICT);
        }
    }

    private static void playingFromAirPlay(SonosRig rig, int player) {
        rig.sonos.report(player, new PlayerReport(null, "x-sonos-vli:abc:airplay", SourceKind.AIRPLAY, null, null,
            null, TrackState.ABSENT, null, null, null));
    }

    @Test
    void aStreamIsPlayedOnARoomPlayingFromAirPlay() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            playingFromAirPlay(rig, 1);
            var target = StreamUrls.target("http://h.example.com/stream", "Radio One");

            Outcome outcome = rig.run(1, new StreamSpec(target, null, null));

            assertThat(outcome).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(rig.sonos.calls()).containsExactly("playStream(1,Radio One)");
        }
    }

    @Test
    void aRoomPlayingFromAirPlayJoinsAGroup() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            playingFromAirPlay(rig, 1);

            Outcome outcome = rig.run(1, new GroupSpec("room_1", "room_2"));

            assertThat(outcome).isInstanceOf(Outcome.Succeeded.class);
            assertThat(rig.sonos.calls()).contains("join(1,2)");
        }
    }

    @Test
    void aRoomPlayingFromAirPlayLeavesItsGroup() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            playingFromAirPlay(rig, 2);

            Outcome outcome = rig.run(2, new UngroupSpec("room_2"));

            assertThat(outcome).isInstanceOf(Outcome.Succeeded.class);
            assertThat(rig.sonos.calls()).contains("leave(2)");
        }
    }

    @Test
    void aVolumeStepIsAppliedToARoomPlayingFromAirPlay() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            playingFromAirPlay(rig, 1);
            rig.sonos.volumeOf(1, 20);

            Outcome outcome = rig.run(1, new VolumeStepSpec(VolumeStepSpec.Direction.UP, 1, 3, 60));

            assertThat(outcome).isInstanceOf(Outcome.Succeeded.class);
            assertThat(rig.sonos.calls()).contains("setVolume(1,23)");
        }
    }
}
