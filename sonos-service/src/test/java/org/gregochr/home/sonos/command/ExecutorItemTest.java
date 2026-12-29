package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.gregochr.home.sonos.command.PauseSteps.busy;
import static org.gregochr.home.sonos.command.PauseSteps.key;
import static org.gregochr.home.sonos.testing.Outcomes.problem;

import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.RampEffect;
import org.gregochr.home.platform.core.media.MusicItem;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.device.SpeakerItem;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.ItemTarget;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.Shuffle;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.room.RoomState;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.CheckedExecutor;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.ItemPlay;
import org.gregochr.home.sonos.testing.Gate;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.upnp.UpnpFaults;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Playing a music service's item (docs/STEP-12.md section 3). */
class ExecutorItemTest {

    private static final String ID = "pl.00000000000000000000000000000000";

    private static ItemSpec item(List<String> members, Integer volume) {
        return new ItemSpec(new ItemTarget(new MusicItem(MusicItem.Provider.APPLE_MUSIC, MusicItem.Type.PLAYLIST, ID),
            "Dinner"), members, volume);
    }

    private static List<String> withoutRefreshes(SonosRig rig) {
        return rig.sonos.calls().stream().filter(call -> !call.startsWith("refresh(")).toList();
    }

    @Test
    void anItemIsPlayedOnTheCoordinatorOfTheRoomsGroup() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            assertThat(rig.run(2, item(null, null))).isEqualTo(new Outcome.Succeeded(false, null));

            assertThat(rig.sonos.calls()).containsExactly("playItem(1,playlist)");
        }
    }

    @Test
    void membersAndAVolumeAreWrittenBeforeTheItemPlays() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            assertThat(rig.runQueued(1, item(List.of("room_2"), 30))).isEqualTo(new Outcome.Succeeded(false, null));

            assertThat(withoutRefreshes(rig)).containsExactly("readTopology(1)", "setVolume(1,30)",
                "setVolume(2,30)", "join(2,1)", "readTopology(1)", "playItem(1,playlist)");
        }
    }

    @Test
    void membersThatLeaveAGroupedRoomOnItsOwnMakeItTheCoordinatorTheItemPlaysOn() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            assertThat(rig.runQueued(2, item(List.of(), null))).isEqualTo(new Outcome.Succeeded(false, null));

            assertThat(withoutRefreshes(rig)).containsSubsequence("leave(2)", "playItem(2,playlist)")
                .doesNotContain("playItem(1,playlist)");
        }
    }

    @Test
    void theAddMayTakeFifteenSecondsAndEveryOtherCallFive() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.run(1, item(null, null));

            ItemPlay played = rig.sonos.items().get(0);
            assertThat(played.addDeadline().remaining()).isEqualTo(Duration.ofSeconds(15));
            assertThat(played.callDeadline().remaining()).isEqualTo(Duration.ofSeconds(5));
        }
    }

    /** The volume is held for 20 s of the command's 30, so the add has only the 10 s that are left. */
    @Test
    void theAddEndsNoLaterThanTheCommandDoes() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            Gate volume = rig.sonos.hold(Step.SET_VOLUME, 1);
            CommandId command = rig.queues.enqueue(rig.room(1), item(null, 30), SonosRig.CLIENT);
            Eventually.await("the volume to be set", () -> rig.sonos.calls().contains("setVolume(1,30)"));
            rig.clock.advance(Duration.ofSeconds(20));
            volume.release();
            rig.await(command);

            assertThat(rig.sonos.items().get(0).addDeadline().remaining()).isEqualTo(Duration.ofSeconds(10));
        }
    }

    static Stream<Arguments> failures() {
        return Stream.of(
            Arguments.of(new CallResult.TimedOut<Void>(Step.ADD_TO_QUEUE), ProblemType.DEVICE_TIMEOUT,
                "add-to-queue", null),
            Arguments.of(new CallResult.Refused<Void>(Refusal.NOT_COORDINATOR_OR_UNPLAYABLE, 800, Step.ADD_TO_QUEUE),
                ProblemType.CONFLICT, "add-to-queue", "unplayable"),
            // What a speaker answers for a playlist or an album it does not know, as the client maps the fault.
            Arguments.of(new CallResult.Refused<Void>(UpnpFaults.refusal(804), 804, Step.ADD_TO_QUEUE),
                ProblemType.CONFLICT, "add-to-queue", "unplayable"),
            Arguments.of(new CallResult.TimedOut<Void>(Step.SEEK), ProblemType.DEVICE_TIMEOUT, "seek", null));
    }

    @ParameterizedTest
    @MethodSource("failures")
    void aFailureNamesTheRoomTheItemAndTheStep(CallResult.Failure<Void> failure, ProblemType type, String step,
                                               String reason) throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.failNext(Step.PLAY, 1, failure);

            Problem problem = problem(rig.run(1, item(null, null)));

            assertThat(problem.type()).isEqualTo(type);
            assertThat(problem.extensions()).containsEntry("room", "room_1")
                .containsEntry("item", "apple-music:playlist:" + ID).containsEntry("failedStep", step);
            assertThat(problem.extensions().get("reason")).isEqualTo(reason);
            assertThat(rig.sonos.calls()).containsOnlyOnce("playItem(1,playlist)");
        }
    }

    @Test
    void anItemThatWaitsMoreThanFiveSecondsIsDroppedStale() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            CheckedExecutor.Parked ahead = busy(rig, 1);
            CommandId command = rig.commands.item(key(rig, 1), Bodies.json(
                "{\"item\":{\"provider\":\"apple-music\",\"type\":\"album\",\"id\":\"1\"}}"), SonosRig.CLIENT);

            rig.clock.advance(Duration.ofSeconds(5).plusNanos(1));
            ahead.release();

            assertThat(PauseSteps.outcome(rig, command)).isEqualTo(new Outcome.DroppedStale());
            assertThat(rig.sonos.items()).isEmpty();
        }
    }

    private static final String ALBUM_BODY = "{\"item\":{\"provider\":\"apple-music\",\"type\":\"album\","
        + "\"id\":\"1\"}}";

    @Test
    void theCommandPlaysWhatTheBodyNames() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            CommandId command = rig.commands.item(key(rig, 1), Bodies.json(ALBUM_BODY), SonosRig.CLIENT);

            assertThat(PauseSteps.outcome(rig, command)).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(rig.sonos.items()).singleElement().extracting(ItemPlay::target)
                .isEqualTo(new ItemTarget(new MusicItem(MusicItem.Provider.APPLE_MUSIC, MusicItem.Type.ALBUM, "1"),
                    ""));
        }
    }

    @ParameterizedTest
    @CsvSource({"true, ON", "false, OFF"})
    void theCommandCarriesTheShuffleTheBodyAsks(boolean asked, Shuffle expected) throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            CommandId command = rig.commands.item(key(rig, 1),
                Bodies.json(ALBUM_BODY.replaceFirst("\\{", "{\"shuffle\":" + asked + ",")), SonosRig.CLIENT);

            assertThat(PauseSteps.outcome(rig, command)).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(rig.sonos.items()).singleElement().extracting(played -> played.target().shuffle())
                .isEqualTo(expected);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", "false", "\"yes\""})
    void aFavouriteOrAStreamThatAsksForShuffleIsRefused(String value) throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.listed();
            String stream = "{\"url\":\"http://h.example.com/s\",\"title\":\"Radio\",\"shuffle\":" + value + "}";
            relay.rig.sonos.clearCalls();

            assertThatThrownBy(() -> relay.commands.stream("room_1", Bodies.json(stream), SonosRig.CLIENT))
                .isInstanceOfSatisfying(CommandRejectedException.class, ExecutorItemTest::saysShuffle);
            assertThatThrownBy(() -> relay.commands.favourite("room_1", RelayRig.ALIAS,
                Bodies.json("{\"shuffle\":" + value + "}"), SonosRig.CLIENT))
                .isInstanceOfSatisfying(CommandRejectedException.class, ExecutorItemTest::saysShuffle);
        }
    }

    @Test
    void aFavouriteOrAStreamWhoseShuffleIsNullIsPlayedAsWithoutIt() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.listed();

            assertThatCode(() -> relay.commands.stream("room_1", Bodies.json(
                "{\"url\":\"http://h.example.com/s\",\"title\":\"Radio\",\"shuffle\":null}"), SonosRig.CLIENT))
                .doesNotThrowAnyException();
            assertThatCode(() -> relay.commands.favourite("room_1", RelayRig.ALIAS,
                Bodies.json("{\"shuffle\":null}"), SonosRig.CLIENT)).doesNotThrowAnyException();
        }
    }

    private static void saysShuffle(CommandRejectedException refused) {
        assertThat(refused.problem().type()).isEqualTo(ProblemType.INVALID_REQUEST);
        assertThat(refused.problem().detail()).contains("shuffle");
    }

    @Test
    void onlyAPlayThatKeepsTheGroupNeedsItsCoordinatorOnline() {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            rig.sonos.statusOf(1, false, false);

            assertThatThrownBy(() -> rig.commands.item(key(rig, 2), Bodies.json(ALBUM_BODY), SonosRig.CLIENT))
                .isInstanceOf(CommandRejectedException.class);
            assertThatCode(() -> rig.commands.item(key(rig, 2),
                Bodies.json(ALBUM_BODY.replaceFirst("\\{", "{\"members\":[],")), SonosRig.CLIENT))
                .doesNotThrowAnyException();
        }
    }

    @Test
    void anItemEndsARampOnlyWhenItSetsAVolume() {
        assertThat(item(null, null).onRamp(SonosKinds.VOLUME)).isEqualTo(RampEffect.NONE);
        assertThat(item(null, 10).onRamp(SonosKinds.VOLUME)).isInstanceOf(RampEffect.Cancel.class);
        assertThat(item(null, null).staleAfter()).contains(Duration.ofSeconds(5));
        assertThat(item(null, null).family()).isEmpty();
        assertThat(item(null, null).name()).isEqualTo("item");
        assertThat(item(null, null).toString()).doesNotContain(ID).doesNotContain("Dinner").startsWith("ItemSpec[");
        assertThat(item(null, null).target())
            .hasToString("ItemTarget[MusicItem[apple-music:playlist]]");
        assertThat(item(null, null).uri()).isEqualTo("x-rincon-cpcontainer:1006206cplaylist%3a" + ID);
        assertThat(item(null, null).target().item().toString()).isEqualTo("MusicItem[apple-music:playlist]");
        assertThat(SpeakerItem.of(item(null, null).target().item()))
            .hasToString("SpeakerItem[upnpClass=object.container.playlistContainer]");
    }

    @Test
    void anItemMarksNoFavouriteAndNoStreamTitleInState() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.run(1, item(null, null));

            rig.sonos.report(1, new PlayerReport(null, SpeakerItem.of(item(null, null).target().item()).uri(),
                SourceKind.QUEUE, null, null, null, TrackState.ABSENT, null, null, null));

            RoomState state = (RoomState) rig.store.get(rig.room(1)).reported();
            assertThat(state.favourite()).isNull();
            assertThat(state.streamTitle()).isNull();
            assertThat(state.item().id()).isEqualTo(ID);
            assertThat(state.toString()).doesNotContain("Dinner").doesNotContain(ID);
        }
    }

    @Test
    void theRelayLetsGoOfARoomThatPlaysAnItem() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.moved(1);
            assertThat(relay.plays.rooms().of(FakeIds.player(1)).intent).isNotNull();

            assertThat(relay.rig.runQueued(1, item(null, null))).isEqualTo(new Outcome.Succeeded(false, null));

            assertThat(relay.plays.rooms().of(FakeIds.player(1)).intent).isNull();
        }
    }

    /**
     * A favourite's play is remembered as the rooms' last play, so that only what comes after it ends its claim; an
     * item's is not, as a stream's is not, so it ends an earlier favourite's claim.
     */
    @Test
    void anItemIsCountedAsAStreamsPlayIs() {
        try (SonosRig rig = SonosRig.planning(1)) {
            rig.counts.acceptedPlay(List.of(FakeIds.player(1)));
            assertThat(rig.counts.unchangedSincePlay(FakeIds.player(1)).getAsBoolean()).isTrue();

            rig.commands.item(key(rig, 1), Bodies.json("{\"item\":{\"provider\":\"apple-music\",\"type\":\"album\","
                + "\"id\":\"1\"}}"), SonosRig.CLIENT);

            assertThat(rig.counts.unchangedSincePlay(FakeIds.player(1)).getAsBoolean()).isFalse();
        }
    }

    /** A station by its number is played as a favourite is, so it is remembered as the rooms' last play. */
    @Test
    void aStationByNumberIsCountedAsAFavouritesPlayIs() {
        try (SonosRig rig = SonosRig.planning(1)) {
            rig.counts.acceptedPlay(List.of(FakeIds.player(1)));
            rig.counts.accepted(List.of(FakeIds.player(1)));
            assertThat(rig.counts.unchangedSincePlay(FakeIds.player(1)).getAsBoolean()).isFalse();

            rig.commands.item(key(rig, 1), Bodies.json("{\"item\":{\"provider\":\"global-player\","
                + "\"type\":\"station\",\"id\":\"global_svc_901\"}}"), SonosRig.CLIENT);

            assertThat(rig.counts.unchangedSincePlay(FakeIds.player(1)).getAsBoolean()).isTrue();
        }
    }
}
