package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.StreamTarget;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.TestSettings;
import org.junit.jupiter.api.Test;

/** What the group, favourite and stream endpoints check before they queue anything. */
class SonosCommandsTopologyTest {

    private static final String CLIENT = "a";

    private static Problem rejected(Runnable call) {
        return thrown(call).problem();
    }

    private static CommandRejectedException thrown(Runnable call) {
        try {
            call.run();
        } catch (CommandRejectedException e) {
            return e;
        }
        throw new AssertionError("The command was accepted");
    }

    private static SonosRig rig(int... players) {
        SonosRig rig = SonosRig.planning(TestSettings.of(3, 60, Map.of(), "room_1", Map.of(), Map.of()), players);
        rig.states.favouritesLoaded(List.of(new Favourite("FV:2/1", "Jazz Mix", FavouriteType.INSTANT_PLAY,
            "x-sonosapi-stream:9", "<DIDL/>", "object.item.audioItem.audioBroadcast")));
        return rig;
    }

    private static SonosRig live(int... players) {
        SonosRig rig = SonosRig.of(TestSettings.of(3, 60, Map.of(), "room_1", Map.of(), Map.of()), players);
        rig.states.favouritesLoaded(List.of(new Favourite("FV:2/1", "Jazz Mix", FavouriteType.INSTANT_PLAY,
            "x-sonosapi-stream:9", "<DIDL/>", "object.item.audioItem.audioBroadcast")));
        return rig;
    }

    private static CommandStatus status(SonosRig rig, CommandId id) {
        return rig.queues.status(id).orElseThrow();
    }

    private static String name(SonosRig rig, CommandId id) {
        return status(rig, id).command();
    }

    @Test
    void aGroupNamingItsTargetIsQueuedWithTheSpecOfThatTarget() throws Exception {
        try (SonosRig rig = rig(1, 2, 3)) {
            CommandId id = rig.commands.group("room_2", Bodies.json("{\"to\":\"room_3\"}"), CLIENT);

            assertThat(status(rig, id).phase()).isEqualTo(CommandStatus.Phase.QUEUED);
            assertThat(name(rig, id)).isEqualTo("group");
        }
    }

    @Test
    void aGroupRunsAgainstTheRoomItNamedAndTheDefaultWhenItNamedNone() throws Exception {
        try (SonosRig rig = live(1, 2, 3)) {
            rig.await(rig.commands.group("room_2", Bodies.json("{\"to\":\"room_3\"}"), CLIENT));
            rig.await(rig.commands.group("room_3", null, CLIENT));

            assertThat(rig.sonos.calls()).contains("join(2,3)", "join(3,1)");
        }
    }

    @Test
    void aGroupWithNoTargetJoinsTheDefaultCoordinatorWhateverTheBodyIs() throws Exception {
        try (SonosRig rig = rig(1, 2)) {
            assertThat(rig.commands.group("room_2", null, CLIENT)).isNotNull();
            assertThat(rig.commands.group("room_2", Bodies.json("{}"), CLIENT)).isNotNull();
            assertThat(rig.commands.group("room_2", Bodies.json("{\"to\":null}"), CLIENT)).isNotNull();
        }
    }

    @Test
    void aGroupWithNoTargetAndNoDefaultIs400WithItsReason() throws Exception {
        try (SonosRig rig = SonosRig.planning(1, 2)) {
            Problem problem = rejected(() -> rig.commands.group("room_2", null, CLIENT));

            assertThat(problem.type()).isEqualTo(ProblemType.INVALID_REQUEST);
            assertThat(problem.extensions()).containsEntry("reason", "no-default-coordinator");
        }
    }

    @Test
    void aTargetThatIsNotARoomIs400WithItsReason() throws Exception {
        try (SonosRig rig = rig(1, 2)) {
            for (String to : List.of("kitchen", "Not A Key!")) {
                Problem problem = rejected(() -> rig.commands.group("room_2",
                    Bodies.json("{\"to\":\"" + to + "\"}"), CLIENT));

                assertThat(problem.type()).isEqualTo(ProblemType.INVALID_REQUEST);
                assertThat(problem.extensions()).containsEntry("reason", "unknown-target");
            }
        }
    }

    @Test
    void aRoomJoiningItselfIs409AndNeedsNoDevice() throws Exception {
        try (SonosRig rig = rig(1, 2)) {
            Problem problem = rejected(() -> rig.commands.group("room_2", Bodies.json("{\"to\":\"room_2\"}"),
                CLIENT));

            assertThat(problem.type()).isEqualTo(ProblemType.CONFLICT);
            assertThat(problem.extensions()).containsEntry("reason", "self-join");
        }
    }

    @Test
    void aBodyThatIsNotAnObjectOrWhoseTargetIsNotAStringIs400() throws Exception {
        try (SonosRig rig = rig(1, 2)) {
            assertThat(rejected(() -> rig.commands.group("room_2", Bodies.json("[1]"), CLIENT)).type())
                .isEqualTo(ProblemType.INVALID_REQUEST);
            assertThat(rejected(() -> rig.commands.group("room_2", Bodies.json("{\"to\":5}"), CLIENT)).type())
                .isEqualTo(ProblemType.INVALID_REQUEST);
        }
    }

    @Test
    void aGroupNeedsBothRoomsOnlineAndTheRoomToExist() throws Exception {
        try (SonosRig rig = rig(1, 2)) {
            assertThat(rejected(() -> rig.commands.group("kitchen", null, CLIENT)).type())
                .isEqualTo(ProblemType.UNKNOWN_RESOURCE);
            rig.sonos.statusOf(1, false, false);
            assertThat(rejected(() -> rig.commands.group("room_2", null, CLIENT)).type())
                .isEqualTo(ProblemType.DEVICE_OFFLINE);
            rig.sonos.statusOf(1, true, false);
            rig.sonos.statusOf(2, false, false);
            assertThat(rejected(() -> rig.commands.group("room_2", null, CLIENT)).type())
                .isEqualTo(ProblemType.DEVICE_OFFLINE);
        }
    }

    @Test
    void anUngroupIsQueuedForAKnownRoomAndRefusedForAnUnknownOne() throws Exception {
        try (SonosRig rig = rig(1, 2)) {
            CommandId id = rig.commands.ungroup("room_2", CLIENT);

            assertThat(name(rig, id)).isEqualTo("ungroup");
            assertThat(rejected(() -> rig.commands.ungroup("kitchen", CLIENT)).type())
                .isEqualTo(ProblemType.UNKNOWN_RESOURCE);
        }
    }

    @Test
    void aToggleCarriesTheDefaultCoordinatorAndIsRefusedOnTheDefaultsOwnRoom() throws Exception {
        try (SonosRig rig = rig(1, 2)) {
            CommandId id = rig.commands.groupToggle("room_2", CLIENT);

            assertThat(name(rig, id)).isEqualTo("group-toggle");
            Problem problem = rejected(() -> rig.commands.groupToggle("room_1", CLIENT));
            assertThat(problem.type()).isEqualTo(ProblemType.CONFLICT);
            assertThat(problem.extensions()).containsEntry("reason", "self-join");
        }
    }

    @Test
    void aToggleWithNoDefaultCoordinatorIs400() throws Exception {
        try (SonosRig rig = SonosRig.planning(1, 2)) {
            assertThat(rejected(() -> rig.commands.groupToggle("room_2", CLIENT)).extensions())
                .containsEntry("reason", "no-default-coordinator");
        }
    }

    @Test
    void aToggleWhoseDefaultIsNotARoomIs400() throws Exception {
        try (SonosRig rig = SonosRig.planning(
            TestSettings.of(3, 60, Map.of(), "kitchen", Map.of(), Map.of()), 1, 2)) {
            assertThat(rejected(() -> rig.commands.groupToggle("room_2", CLIENT)).extensions())
                .containsEntry("reason", "no-default-coordinator");
        }
    }

    @Test
    void aGroupWithNoToWhoseDefaultIsNotARoomIs400WithNoDefaultCoordinator() throws Exception {
        try (SonosRig rig = SonosRig.planning(
            TestSettings.of(3, 60, Map.of(), "kitchen", Map.of(), Map.of()), 1, 2)) {
            assertThat(rejected(() -> rig.commands.group("room_2", null, CLIENT)).extensions())
                .containsEntry("reason", "no-default-coordinator");
        }
    }

    @Test
    void aFavouriteIsQueuedWithItsHashedIdAndNoBodyIsNeeded() throws Exception {
        try (SonosRig rig = live(1, 2)) {
            rig.await(rig.commands.favourite("room_1", "jazz_mix", null, CLIENT));

            assertThat(rig.sonos.favouriteIds()).containsExactly(rig.states.catalogue().favourites().get(0).id());
            assertThat(rig.sonos.calls()).containsExactly("playFavourite(1)");
        }
    }

    @Test
    void aFavouriteWithMembersAndAVolumeIsQueuedWithBoth() throws Exception {
        try (SonosRig rig = live(1, 2, 3)) {
            rig.await(rig.commands.favourite("room_1", "jazz_mix",
                Bodies.json("{\"members\":[\"room_3\",\"room_2\"],\"volume\":25}"), CLIENT));

            assertThat(rig.sonos.calls().stream().filter(call -> !call.startsWith("refresh(")).toList())
                .containsExactly("readTopology(1)", "setVolume(1,25)", "setVolume(2,25)", "setVolume(3,25)",
                    "join(2,1)", "join(3,1)", "readTopology(1)", "playFavourite(1)");
        }
    }

    @Test
    void anEmptyMembersListIsAGroupOfJustThisRoomAndNullKeepsTheGrouping() throws Exception {
        try (SonosRig rig = SonosRig.grouped(TestSettings.defaults(), 1, 2)) {
            rig.states.favouritesLoaded(List.of(new Favourite("FV:2/1", "Jazz Mix", FavouriteType.INSTANT_PLAY,
                "x-sonosapi-stream:9", "<DIDL/>", "object.item.audioItem.audioBroadcast")));

            rig.await(rig.commands.favourite("room_1", "jazz_mix", Bodies.json("{\"members\":null}"), CLIENT));
            assertThat(rig.sonos.calls()).containsExactly("playFavourite(1)");

            rig.sonos.clearCalls();
            rig.await(rig.commands.favourite("room_1", "jazz_mix", Bodies.json("{\"members\":[]}"), CLIENT));
            assertThat(rig.sonos.calls()).contains("leave(2)").endsWith("playFavourite(1)");
        }
    }

    @Test
    void anUnknownFavouriteIs404AndAsksForTheListToBeReadAgain() throws Exception {
        try (SonosRig rig = rig(1)) {
            Problem problem = rejected(() -> rig.commands.favourite("room_1", "nothing", null, CLIENT));
            Problem malformed = rejected(() -> rig.commands.favourite("room_1", "No Such!", null, CLIENT));

            assertThat(problem.type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
            assertThat(malformed.type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
            assertThat(rig.refreshCount()).isEqualTo(2);
        }
    }

    @Test
    void theAliasIsCheckedBeforeTheBodyAndTheRoomBeforeTheAlias() throws Exception {
        try (SonosRig rig = rig(1)) {
            assertThat(rejected(() -> rig.commands.favourite("room_1", "nothing", Bodies.json("{\"volume\":900}"),
                CLIENT)).type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
            assertThat(rejected(() -> rig.commands.favourite("kitchen", "nothing", null, CLIENT)).type())
                .isEqualTo(ProblemType.UNKNOWN_RESOURCE);
            assertThat(rig.refreshCount()).isEqualTo(1);
        }
    }

    @Test
    void membersThatBreakARuleAre400() throws Exception {
        try (SonosRig rig = rig(1, 2)) {
            List<String> bodies = List.of("{\"members\":\"room_2\"}", "{\"members\":[2]}",
                "{\"members\":[\"room_1\"]}", "{\"members\":[\"room_2\",\"room_2\"]}", "[]",
                "{\"members\":[" + "\"room_2\",".repeat(32) + "\"room_2\"]}");

            for (String body : bodies) {
                assertThat(rejected(() -> rig.commands.favourite("room_1", "jazz_mix", Bodies.json(body), CLIENT))
                    .type()).as(body).isEqualTo(ProblemType.INVALID_REQUEST);
            }
        }
    }

    @Test
    void membersThatAreNotRoomsAreListedSortedAndThoseWithAMalformedKeyAreMasked() throws Exception {
        try (SonosRig rig = rig(1, 2)) {
            Problem problem = rejected(() -> rig.commands.favourite("room_1", "jazz_mix",
                Bodies.json("{\"members\":[\"zzz\",\"room_2\",\"aaa\",\"Not A Key!\"]}"), CLIENT));

            assertThat(problem.type()).isEqualTo(ProblemType.INVALID_REQUEST);
            assertThat(problem.extensions()).containsEntry("invalidMembers", "<invalid>,aaa,zzz");
            assertThat(problem.toString()).doesNotContain("Not A Key");
        }
    }

    @Test
    void aVolumeThatIsNotAnIntegerFrom0To100Is400() throws Exception {
        try (SonosRig rig = rig(1)) {
            for (String volume : List.of("101", "-1", "\"5\"", "1.5", "true", "99999999999")) {
                assertThat(rejected(() -> rig.commands.favourite("room_1", "jazz_mix",
                    Bodies.json("{\"volume\":" + volume + "}"), CLIENT)).type()).as(volume)
                    .isEqualTo(ProblemType.INVALID_REQUEST);
            }
            assertThat(rig.commands.favourite("room_1", "jazz_mix", Bodies.json("{\"volume\":0}"), CLIENT))
                .isNotNull();
            assertThat(rig.commands.favourite("room_1", "jazz_mix", Bodies.json("{\"volume\":100}"), CLIENT))
                .isNotNull();
        }
    }

    @Test
    void anOfflineMemberIs503AndASleepingOrRefusingOneToo() throws Exception {
        try (SonosRig rig = rig(1, 2)) {
            rig.sonos.statusOf(2, false, false);
            assertThat(rejected(() -> rig.commands.favourite("room_1", "jazz_mix",
                Bodies.json("{\"members\":[\"room_2\"]}"), CLIENT)).type()).isEqualTo(ProblemType.DEVICE_OFFLINE);
            rig.sonos.statusOf(2, true, true);
            assertThat(rejected(() -> rig.commands.favourite("room_1", "jazz_mix",
                Bodies.json("{\"members\":[\"room_2\"]}"), CLIENT)).type()).isEqualTo(ProblemType.DEVICE_OFFLINE);
        }
    }

    @Test
    void aPlayWithMembersDoesNotNeedItsCurrentCoordinatorOnline() throws Exception {
        try (SonosRig rig = rig(1, 2)) {
            rig.sonos.publish(org.gregochr.home.sonos.testing.Topologies.grouped(5, 1, 2));
            rig.sonos.statusOf(1, false, false);

            assertThat(rejected(() -> rig.commands.favourite("room_2", "jazz_mix", null, CLIENT)).type())
                .isEqualTo(ProblemType.DEVICE_OFFLINE);
            assertThat(rig.commands.favourite("room_2", "jazz_mix", Bodies.json("{\"members\":[]}"), CLIENT))
                .isNotNull();
        }
    }

    @Test
    void aStreamIsQueuedWithTheTargetTheUrlRulesBuild() throws Exception {
        try (SonosRig rig = live(1, 2)) {
            rig.await(rig.commands.stream("room_1", Bodies.json("{\"url\":\"http://h.example.com/a\","
                + "\"title\":\"Radio\",\"members\":[\"room_2\"],\"volume\":10}"), CLIENT));

            assertThat(rig.sonos.streams())
                .containsExactly(new StreamTarget("x-rincon-mp3radio://h.example.com/a", "Radio"));
            assertThat(rig.sonos.calls()).contains("setVolume(1,10)", "setVolume(2,10)", "join(2,1)");
        }
    }

    @Test
    void aStreamBodyThatBreaksARuleIs400() throws Exception {
        try (SonosRig rig = rig(1, 2)) {
            List<String> bodies = List.of("{}", "{\"url\":\"http://h.example.com/a\"}", "{\"title\":\"T\"}",
                "{\"url\":5,\"title\":\"T\"}", "{\"url\":\"ftp://h.example.com/a\",\"title\":\"T\"}",
                "{\"url\":\"http://h.example.com/a\",\"title\":\" \"}", "[]",
                "{\"url\":\"http://h.example.com/a\",\"title\":\"T\",\"volume\":101}");

            for (String body : bodies) {
                assertThat(rejected(() -> rig.commands.stream("room_1", Bodies.json(body), CLIENT)).type())
                    .as(body).isEqualTo(ProblemType.INVALID_REQUEST);
            }
            assertThatThrownBy(() -> rig.commands.stream("room_1", null, CLIENT))
                .isInstanceOf(CommandRejectedException.class);
        }
    }

    @Test
    void aStreamCheckErrorNeverEchoesTheUrl() throws Exception {
        try (SonosRig rig = rig(1)) {
            CommandRejectedException e = thrown(() -> rig.commands.stream("room_1",
                Bodies.json("{\"url\":\"ftp://user:secret-token@h.example.com/a\",\"title\":\"T\"}"), CLIENT));

            assertThat(e.problem().toString()).doesNotContain("secret-token");
        }
    }

    @Test
    void aQueuedGroupIsSupersededByALaterUngroupAndNothingElse() throws Exception {
        try (SonosRig rig = rig(1, 2)) {
            CommandId group = rig.commands.group("room_2", null, CLIENT);
            CommandId toggle = rig.commands.groupToggle("room_2", CLIENT);
            CommandId volume = rig.commands.setVolume("room_2", Bodies.value(10), CLIENT);

            CommandId ungroup = rig.commands.ungroup("room_2", CLIENT);

            assertThat(rig.outcomeOf(group)).isEqualTo(new Outcome.Superseded(ungroup));
            assertThat(rig.outcomeOf(toggle)).isEqualTo(new Outcome.Superseded(ungroup));
            assertThat(status(rig, volume).phase()).isEqualTo(CommandStatus.Phase.QUEUED);
            assertThat(status(rig, ungroup).phase()).isEqualTo(CommandStatus.Phase.QUEUED);
        }
    }

    @Test
    void aToggleDoesNotSupersedeAGroupBecauseItReadsAtRunTime() throws Exception {
        try (SonosRig rig = rig(1, 2)) {
            CommandId group = rig.commands.group("room_2", null, CLIENT);

            CommandId toggle = rig.commands.groupToggle("room_2", CLIENT);

            assertThat(status(rig, group).phase()).isEqualTo(CommandStatus.Phase.QUEUED);
            assertThat(status(rig, toggle).phase()).isEqualTo(CommandStatus.Phase.QUEUED);
        }
    }

    @Test
    void aQueuedFavouriteBetweenAGroupAndAnUngroupKeepsTheGroupSoTheThreeRunInOrder() throws Exception {
        try (SonosRig rig = rig(1, 2)) {
            CommandId group = rig.commands.group("room_2", null, CLIENT);
            CommandId play = rig.commands.favourite("room_2", "jazz_mix", null, CLIENT);

            CommandId ungroup = rig.commands.ungroup("room_2", CLIENT);

            assertThat(status(rig, group).phase()).isEqualTo(CommandStatus.Phase.QUEUED);
            assertThat(status(rig, play).phase()).isEqualTo(CommandStatus.Phase.QUEUED);
            assertThat(status(rig, ungroup).phase()).isEqualTo(CommandStatus.Phase.QUEUED);
        }
    }

    @Test
    void groupFavouriteAndUngroupRunInTheOrderTheyWereAccepted() throws Exception {
        try (SonosRig rig = live(1, 2)) {
            CommandId group = rig.commands.group("room_2", null, CLIENT);
            CommandId play = rig.commands.favourite("room_2", "jazz_mix", null, CLIENT);
            CommandId ungroup = rig.commands.ungroup("room_2", CLIENT);

            rig.await(group);
            rig.await(play);
            rig.await(ungroup);

            assertThat(rig.sonos.calls().stream().filter(call -> call.startsWith("join") || call.startsWith("leave")
                || call.startsWith("playFavourite")).toList())
                .containsExactly("join(2,1)", "playFavourite(1)", "leave(2)");
        }
    }
}
