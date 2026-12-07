package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.hue.catalogue.HueKinds;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What each dispatcher method does, with no Spring: the order of the checks (offline, then the name, then the body),
 * and the resource and spec each endpoint queues, read back from the real queues through a recording executor.
 */
class HueCommandsRulesTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final String CLIENT = "the-client";

    private HueRig rig;
    private CapturingQueues capture;
    private HueCommands commands;

    @BeforeEach
    void start() throws Exception {
        rig = HueRig.planning();
        capture = new CapturingQueues(rig);
        commands = capture.commands;
    }

    @AfterEach
    void stop() {
        capture.close();
        rig.close();
    }

    private static JsonNode json(String text) {
        return MAPPER.readTree(text);
    }

    private static void assertRejected(Runnable call, ProblemType type) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(CommandRejectedException.class,
            e -> assertThat(e.problem().type()).isEqualTo(type));
    }

    private void assertQueued(CommandId id, ResourceId resource, HueSpec spec) throws Exception {
        QueuedCommand command = capture.run(id);
        assertThat(command.resource()).isEqualTo(resource);
        assertThat(command.spec()).isEqualTo(spec);
        assertThat(command.clientId()).isEqualTo(CLIENT);
    }

    // ---- what each endpoint queues ----

    @Test
    void onOffAndToggleQueueTheirSpecOnTheGroupWithTheTransitionAndTheCaller() throws Exception {
        assertQueued(commands.on("rooms", "room_1", json("{\"transitionMs\":400}"), CLIENT), Fx.ROOM_1,
            new OnSpec(400));
        assertQueued(commands.off("zones", "zone_a", json("{\"transitionMs\":0}"), CLIENT), Fx.ZONE_A,
            new OffSpec(0));
        assertQueued(commands.toggle("rooms", "room_1", json("{\"transitionMs\":6553500}"), CLIENT), Fx.ROOM_1,
            new ToggleSpec(6_553_500));
    }

    @Test
    void anAbsentBodyQueuesTheSpecWithNoTransition() throws Exception {
        assertQueued(commands.on("rooms", "room_1", null, CLIENT), Fx.ROOM_1, new OnSpec(null));
        assertQueued(commands.off("rooms", "room_1", null, CLIENT), Fx.ROOM_1, new OffSpec(null));
        assertQueued(commands.toggle("zones", "zone_a", null, CLIENT), Fx.ZONE_A, new ToggleSpec(null));
    }

    @Test
    void aLightQueuesALightSpecWithEveryFieldOfTheBody() throws Exception {
        assertQueued(commands.light("rooms", "room_1",
            json("{\"on\":true,\"brightness\":42.5,\"mirek\":321,\"transitionMs\":900}"), CLIENT), Fx.ROOM_1,
            new LightSpec(true, 42.5, 321, 900));
        assertQueued(commands.light("zones", "zone_a", json("{\"brightness\":10}"), CLIENT), Fx.ZONE_A,
            new LightSpec(null, 10.0, null, null));
        assertQueued(commands.light("zones", "zone_a", json("{\"mirek\":200}"), CLIENT), Fx.ZONE_A,
            new LightSpec(null, null, 200, null));
    }

    @Test
    void aLightWithOnFalseQueuesAnOffThatKeepsTheTransition() throws Exception {
        assertQueued(commands.light("rooms", "room_1", json("{\"on\":false,\"transitionMs\":70}"), CLIENT),
            Fx.ROOM_1, new OffSpec(70));
        assertQueued(commands.light("rooms", "room_1", json("{\"on\":false}"), CLIENT), Fx.ROOM_1,
            new OffSpec(null));
    }

    @Test
    void aRecallQueuesOnTheQueueOfTheScenesGroup() throws Exception {
        assertQueued(commands.recall("room_1_scene_1", null, CLIENT), Fx.ROOM_1,
            new RecallSpec(ResourceKey.of("room_1_scene_1"), RecallMode.ACTIVE, null, null));
        assertQueued(commands.recall("zone_a_scene_8",
            json("{\"mode\":\"dynamic\",\"brightness\":60,\"transitionMs\":3000}"), CLIENT), Fx.ZONE_A,
            new RecallSpec(ResourceKey.of("zone_a_scene_8"), RecallMode.DYNAMIC, 60.0, 3000));
        assertQueued(commands.recall("room_1_scene_1", json("{\"mode\":\"static\"}"), CLIENT), Fx.ROOM_1,
            new RecallSpec(ResourceKey.of("room_1_scene_1"), RecallMode.STATIC, null, null));
    }

    @Test
    void allOffQueuesOnTheHomeResourceWithTheTransition() throws Exception {
        assertQueued(commands.allOff(json("{\"transitionMs\":1500}"), CLIENT), HueKinds.HOME, new AllOffSpec(1500));
        assertQueued(commands.allOff(null, CLIENT), HueKinds.HOME, new AllOffSpec(null));
    }

    @Test
    void aSnapshotQueuesASnapshotSpecOnTheGroup() throws Exception {
        assertQueued(commands.snapshot("rooms", "room_1", CLIENT), Fx.ROOM_1, new SnapshotSpec());
        assertQueued(commands.snapshot("zones", "zone_a", CLIENT), Fx.ZONE_A, new SnapshotSpec());
    }

    @Test
    void aRestoreQueuesTheLengthOfTheFadeOnTheGroup() throws Exception {
        assertQueued(commands.restore("rooms", "room_1", json("{\"transitionMs\":90000}"), CLIENT), Fx.ROOM_1,
            new RestoreSpec(90_000));
        assertQueued(commands.restore("zones", "zone_a", json("{\"positionMs\":4000,\"durationMs\":10000}"), CLIENT),
            Fx.ZONE_A, new RestoreSpec(6000));
    }

    @Test
    void everyCommandReturnsAnIdTheQueuesKnow() {
        CommandId[] ids = {
            commands.on("rooms", "room_1", null, CLIENT), commands.off("rooms", "room_1", null, CLIENT),
            commands.toggle("rooms", "room_1", null, CLIENT),
            commands.light("rooms", "room_1", json("{\"on\":true}"), CLIENT),
            commands.recall("room_1_scene_1", null, CLIENT), commands.allOff(null, CLIENT),
            commands.snapshot("rooms", "room_1", CLIENT),
            commands.restore("rooms", "room_1", json("{\"transitionMs\":1}"), CLIENT)};
        for (CommandId id : ids) {
            assertThat(id).isNotNull();
            assertThat(capture.queues.status(id)).isPresent();
        }
    }

    // ---- unknown names ----

    @ParameterizedTest
    @ValueSource(strings = {"nowhere", "Room 1", "1room", "ROOM_1", "", "zone_a"})
    void aKeyThatIsNoRoomIs404OnEveryGroupEndpoint(String key) {
        assertRejected(() -> commands.on("rooms", key, null, CLIENT), ProblemType.UNKNOWN_RESOURCE);
        assertRejected(() -> commands.off("rooms", key, null, CLIENT), ProblemType.UNKNOWN_RESOURCE);
        assertRejected(() -> commands.toggle("rooms", key, null, CLIENT), ProblemType.UNKNOWN_RESOURCE);
        assertRejected(() -> commands.light("rooms", key, json("{\"on\":true}"), CLIENT),
            ProblemType.UNKNOWN_RESOURCE);
        assertRejected(() -> commands.snapshot("rooms", key, CLIENT), ProblemType.UNKNOWN_RESOURCE);
        assertRejected(() -> commands.restore("rooms", key, json("{\"transitionMs\":1}"), CLIENT),
            ProblemType.UNKNOWN_RESOURCE);
    }

    @Test
    void aNullKeyOrAKindThatIsNotAKindIs404NotAServerError() {
        assertRejected(() -> commands.on("rooms", null, null, CLIENT), ProblemType.UNKNOWN_RESOURCE);
        assertRejected(() -> commands.on(null, "room_1", null, CLIENT), ProblemType.UNKNOWN_RESOURCE);
        assertRejected(() -> commands.on("Rooms", "room_1", null, CLIENT), ProblemType.UNKNOWN_RESOURCE);
        assertRejected(() -> commands.on("1rooms", "room_1", null, CLIENT), ProblemType.UNKNOWN_RESOURCE);
        assertRejected(() -> commands.on("rooms ", "room_1", null, CLIENT), ProblemType.UNKNOWN_RESOURCE);
        assertRejected(() -> commands.on("", "room_1", null, CLIENT), ProblemType.UNKNOWN_RESOURCE);
    }

    @Test
    void aRoomKeyUnderTheZonesKindAndTheOtherWayRoundIs404() {
        assertRejected(() -> commands.on("zones", "room_1", null, CLIENT), ProblemType.UNKNOWN_RESOURCE);
        assertRejected(() -> commands.on("rooms", "zone_a", null, CLIENT), ProblemType.UNKNOWN_RESOURCE);
        assertRejected(() -> commands.on("lights", "room_1", null, CLIENT), ProblemType.UNKNOWN_RESOURCE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"nowhere", "Bad Key", "", "room_1", "1scene"})
    void aSceneKeyThatIsNoSceneIs404(String key) {
        assertRejected(() -> commands.recall(key, null, CLIENT), ProblemType.UNKNOWN_RESOURCE);
    }

    @Test
    void aNullSceneKeyIs404() {
        assertRejected(() -> commands.recall(null, null, CLIENT), ProblemType.UNKNOWN_RESOURCE);
    }

    // ---- the order of the checks ----

    @Test
    void anUnknownNameIs404BeforeABadBodyIs400() {
        JsonNode bad = json("{\"transitionMs\":-1}");
        assertRejected(() -> commands.on("rooms", "nowhere", bad, CLIENT), ProblemType.UNKNOWN_RESOURCE);
        assertRejected(() -> commands.off("rooms", "nowhere", bad, CLIENT), ProblemType.UNKNOWN_RESOURCE);
        assertRejected(() -> commands.toggle("rooms", "nowhere", bad, CLIENT), ProblemType.UNKNOWN_RESOURCE);
        assertRejected(() -> commands.light("rooms", "nowhere", json("{}"), CLIENT), ProblemType.UNKNOWN_RESOURCE);
        assertRejected(() -> commands.restore("rooms", "nowhere", json("{}"), CLIENT), ProblemType.UNKNOWN_RESOURCE);
        assertRejected(() -> commands.recall("nowhere", bad, CLIENT), ProblemType.UNKNOWN_RESOURCE);
    }

    @Test
    void aBadBodyOnAKnownNameIs400AndQueuesNothing() {
        JsonNode bad = json("{\"transitionMs\":-1}");
        assertRejected(() -> commands.on("rooms", "room_1", bad, CLIENT), ProblemType.INVALID_REQUEST);
        assertRejected(() -> commands.off("rooms", "room_1", bad, CLIENT), ProblemType.INVALID_REQUEST);
        assertRejected(() -> commands.toggle("rooms", "room_1", bad, CLIENT), ProblemType.INVALID_REQUEST);
        assertRejected(() -> commands.light("rooms", "room_1", json("{}"), CLIENT), ProblemType.INVALID_REQUEST);
        assertRejected(() -> commands.light("rooms", "room_1", json("{\"on\":false,\"mirek\":300}"), CLIENT),
            ProblemType.INVALID_REQUEST);
        assertRejected(() -> commands.recall("room_1_scene_1", json("{\"mode\":\"loud\"}"), CLIENT),
            ProblemType.INVALID_REQUEST);
        assertRejected(() -> commands.allOff(bad, CLIENT), ProblemType.INVALID_REQUEST);
        assertRejected(() -> commands.restore("rooms", "room_1", json("{}"), CLIENT), ProblemType.INVALID_REQUEST);
        assertThat(capture.seen).isEmpty();
    }

    @Test
    void anOfflineBridgeIs503BeforeAnyLookupOrBodyCheck() {
        rig.service.online(false);
        JsonNode bad = json("{\"transitionMs\":-1}");
        assertRejected(() -> commands.on("rooms", "room_1", null, CLIENT), ProblemType.DEVICE_OFFLINE);
        assertRejected(() -> commands.on("rooms", "nowhere", bad, CLIENT), ProblemType.DEVICE_OFFLINE);
        assertRejected(() -> commands.off("rooms", "room_1", null, CLIENT), ProblemType.DEVICE_OFFLINE);
        assertRejected(() -> commands.toggle("rooms", "room_1", null, CLIENT), ProblemType.DEVICE_OFFLINE);
        assertRejected(() -> commands.light("rooms", "room_1", json("{}"), CLIENT), ProblemType.DEVICE_OFFLINE);
        assertRejected(() -> commands.recall("room_1_scene_1", null, CLIENT), ProblemType.DEVICE_OFFLINE);
        assertRejected(() -> commands.recall("nowhere", bad, CLIENT), ProblemType.DEVICE_OFFLINE);
        assertRejected(() -> commands.allOff(null, CLIENT), ProblemType.DEVICE_OFFLINE);
        assertRejected(() -> commands.snapshot("rooms", "room_1", CLIENT), ProblemType.DEVICE_OFFLINE);
        assertRejected(() -> commands.restore("rooms", "room_1", json("{}"), CLIENT), ProblemType.DEVICE_OFFLINE);
        assertThat(capture.seen).isEmpty();
    }

    @Test
    void aBridgeThatComesBackOnlineTakesCommandsAgain() throws Exception {
        rig.service.online(false);
        assertRejected(() -> commands.on("rooms", "room_1", null, CLIENT), ProblemType.DEVICE_OFFLINE);
        rig.service.online(true);
        assertQueued(commands.on("rooms", "room_1", null, CLIENT), Fx.ROOM_1, new OnSpec(null));
    }
}
