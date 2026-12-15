package org.gregochr.home.admin.read;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.gregochr.home.admin.testing.Bodies;
import org.junit.jupiter.api.Test;

class StateReaderTest {

    private static final String RAMP = "\"ramp\":{\"commandId\":\"00000000-0000-4000-8000-000000000042\","
        + "\"rampKey\":\"dusk-1\",\"curve\":\"cubic\",\"from\":60.00,\"to\":0.00,\"mirekFrom\":222,"
        + "\"mirekTo\":500,\"durationMs\":2100000,\"startAt\":\"2026-12-14T22:00:00.000Z\","
        + "\"endAt\":\"2026-12-14T22:35:00.000Z\",\"thenOff\":true,\"state\":\"running\",\"failures\":1,"
        + "\"lastProblem\":{\"type\":\"urn:home-control:problem:device-timeout\","
        + "\"failedStep\":\"ramp/end\"}}";

    private static SonosState sonos(String body) {
        return ((Read.Got<SonosState>) StateReader.sonos(Bodies.tree(body))).value();
    }

    private static HueState hue(String body) {
        return ((Read.Got<HueState>) StateReader.hue(Bodies.tree(body))).value();
    }

    private static SonosRoom room(SonosState state, String key) {
        return state.rooms().stream().filter(room -> room.key().equals(key)).findFirst().orElseThrow();
    }

    private static HueGroup group(HueState state, String key) {
        return state.groups().stream().filter(group -> group.key().equals(key)).findFirst().orElseThrow();
    }

    @Test
    void aPlayingLeaderIsReadFieldByField() {
        SonosRoom lounge = room(sonos(Bodies.SONOS_STATE), "lounge");

        assertThat(lounge).isEqualTo(new SonosRoom("lounge", true, false, false, "lounge",
            List.of("bed1", "lounge"), "PLAYING", 18, false, false, "Example Song", "Example Artist", "radio",
            "radio_one", null, 22, true, "00000000-0000-4000-8000-000000000001", "0f1e2d3c4b5a6978"));
    }

    @Test
    void aMutedMemberHasNoDesiredAndNoPendingCommand() {
        SonosRoom bed1 = room(sonos(Bodies.SONOS_STATE), "bed1");

        assertThat(bed1.muted()).isTrue();
        assertThat(bed1.desiredPresent()).isFalse();
        assertThat(bed1.desiredVolume()).isNull();
        assertThat(bed1.pendingCommandId()).isNull();
        assertThat(bed1.coordinator()).isEqualTo("lounge");
    }

    @Test
    void aSleepingRoomHasNoMembersAndNoPlayback() {
        SonosRoom sleeper = room(sonos(Bodies.SONOS_STATE), "guest_room");

        assertThat(sleeper.online()).isFalse();
        assertThat(sleeper.apiDisabled()).isFalse();
        assertThat(sleeper.members()).isEmpty();
        assertThat(sleeper.playback()).isNull();
        assertThat(sleeper.volume()).isNull();
        assertThat(sleeper.title()).isNull();
    }

    @Test
    void aGoneRoomIsGoneOnlyForATrueMember() {
        SonosState state = sonos(Bodies.SONOS_STATE);

        assertThat(room(state, "study").gone()).isTrue();
        assertThat(room(state, "lounge").gone()).isFalse();
    }

    @Test
    void theHouseholdStatusIsRead() {
        SonosState state = sonos(Bodies.SONOS_STATE);

        assertThat(state.home()).isEqualTo(new SonosHome(true, null));
        assertThat(state.rooms()).hasSize(4);
    }

    @Test
    void aHouseholdWithNoStatusResourceIsUnknown() {
        SonosState state = sonos("{\"resources\":{}}");

        assertThat(state.home()).isEqualTo(SonosHome.UNKNOWN);
        assertThat(state.rooms()).isEmpty();
    }

    @Test
    void thePendingCommandOfTheHouseholdIsRead() {
        SonosState state = sonos("{\"resources\":{\"household/home\":{\"reported\":{\"online\":false},"
            + "\"pendingCommandId\":\"00000000-0000-4000-8000-000000000009\"}}}");

        assertThat(state.home()).isEqualTo(new SonosHome(false, "00000000-0000-4000-8000-000000000009"));
    }

    @Test
    void aWronglyTypedFieldIsUnknownForThatRoomOnly() {
        SonosState state = sonos("""
            {"resources":{
              "rooms/lounge":{"reported":{"online":"yes","volume":"loud","members":"bed1","gone":"true",
                "playback":7,"muted":1},"desired":{"volume":{"volume":"x"}},"pendingCommandId":5},
              "rooms/bed1":{"reported":{"online":true,"volume":12}}}}
            """);

        SonosRoom lounge = room(state, "lounge");
        assertThat(lounge.online()).isNull();
        assertThat(lounge.volume()).isNull();
        assertThat(lounge.members()).isNull();
        assertThat(lounge.gone()).as("only a JSON true means gone").isFalse();
        assertThat(lounge.muted()).isNull();
        assertThat(lounge.desiredVolume()).isNull();
        assertThat(lounge.pendingCommandId()).isNull();
        assertThat(room(state, "bed1").volume()).isEqualTo(12);
        assertThat(room(state, "bed1").online()).isTrue();
    }

    @Test
    void aResourceWithNoReportedMemberIsEmptyButPresent() {
        SonosState state = sonos("{\"resources\":{\"rooms/lounge\":{}}}");

        SonosRoom lounge = room(state, "lounge");
        assertThat(lounge.online()).isNull();
        assertThat(lounge.desiredPresent()).isFalse();
    }

    @Test
    void unknownFieldsAndUnknownResourcesAreIgnored() {
        SonosState state = sonos("""
            {"service":"sonos","future":[1,2],"resources":{
              "rooms/lounge":{"reported":{"online":true,"newField":{"a":1}},"extra":true},
              "queues/lounge":{"reported":{"online":true}},
              "queues/home":{"reported":{"online":true}},
              "household/other":{"reported":{"online":false}}}}
            """);

        assertThat(state.rooms()).extracting(SonosRoom::key).containsExactly("lounge");
        assertThat(state.home()).isEqualTo(SonosHome.UNKNOWN);
    }

    @Test
    void aRampMemberOfASonosRoomIsIgnoredWhetherItIsAnObjectOrNull() {
        String reported = "\"reported\":{\"online\":true,\"playback\":\"PLAYING\",\"volume\":20}";
        SonosState plain = sonos("{\"resources\":{\"rooms/lounge\":{" + reported + ",\"desired\":null}}}");

        assertThat(sonos("{\"resources\":{\"rooms/lounge\":{" + reported + ",\"desired\":null,"
            + RAMP + "}}}")).isEqualTo(plain);
        assertThat(sonos("{\"resources\":{\"rooms/lounge\":{" + reported + ",\"desired\":null,\"ramp\":null}}}"))
            .isEqualTo(plain);
        assertThat(room(plain, "lounge").volume()).isEqualTo(20);
    }

    @Test
    void aRampMemberOfAHueGroupIsIgnoredWhetherItIsAnObjectOrNull() {
        String reported = "\"reported\":{\"online\":true,\"on\":true,\"brightness\":40.0,\"mirek\":300}";
        HueState plain = hue("{\"resources\":{\"rooms/lounge\":{" + reported + ",\"desired\":null}}}");

        assertThat(hue("{\"resources\":{\"rooms/lounge\":{" + reported + ",\"desired\":null,"
            + RAMP + "}}}")).isEqualTo(plain);
        assertThat(hue("{\"resources\":{\"rooms/lounge\":{" + reported + ",\"desired\":null,\"ramp\":null}}}"))
            .isEqualTo(plain);
        assertThat(group(plain, "lounge").brightness()).isEqualTo(40.0);
    }

    @Test
    void aPathWithoutAValidKeyIsSkipped() {
        SonosState state = sonos("""
            {"resources":{"rooms":{"reported":{}},"/lounge":{"reported":{}},"rooms/":{"reported":{}},
              "rooms/Bad Key":{"reported":{}},"rooms/ok_key":{"reported":{"online":true}}}}
            """);

        assertThat(state.rooms()).extracting(SonosRoom::key).containsExactly("ok_key");
    }

    @Test
    void aBodyWithoutAResourcesObjectIsBadJson() {
        assertThat(StateReader.sonos(Bodies.tree("[]"))).isEqualTo(new Read.Missing<>(Read.BAD_JSON));
        assertThat(StateReader.sonos(Bodies.tree("{\"resources\":[]}"))).isEqualTo(new Read.Missing<>(Read.BAD_JSON));
        assertThat(StateReader.sonos(Bodies.tree("{}"))).isEqualTo(new Read.Missing<>(Read.BAD_JSON));
        assertThat(StateReader.hue(Bodies.tree("\"x\""))).isEqualTo(new Read.Missing<>(Read.BAD_JSON));
        assertThat(StateReader.hue(Bodies.tree("{\"resources\":null}"))).isEqualTo(new Read.Missing<>(Read.BAD_JSON));
    }

    @Test
    void textIsCleanedAndBounded() {
        String longTitle = "t".repeat(500);
        SonosState state = sonos("{\"resources\":{\"rooms/lounge\":{\"reported\":{\"track\":{\"title\":\"A\\u0007B\","
            + "\"artist\":\"" + longTitle + "\"}}}}}");

        SonosRoom lounge = room(state, "lounge");
        assertThat(lounge.title()).isEqualTo("AB");
        assertThat(lounge.artist()).hasSizeLessThanOrEqualTo(200);
    }

    @Test
    void aWellFormedArtIdIsReadAndAnythingElseIsNoArt() {
        SonosState state = sonos("{\"resources\":{\"rooms/lounge\":{\"reported\":{\"art\":\"0f1e2d3c4b5a6978\"}},"
            + "\"rooms/bed1\":{\"reported\":{\"art\":\"NOT-AN-ID\"}},\"rooms/study\":{\"reported\":{}}}}");

        assertThat(room(state, "lounge").art()).isEqualTo("0f1e2d3c4b5a6978");
        assertThat(room(state, "bed1").art()).isNull();
        assertThat(room(state, "study").art()).isNull();
    }

    @Test
    void aGroupIsReadFieldByField() {
        HueGroup lounge = group(hue(Bodies.HUE_STATE), "lounge");

        assertThat(lounge).isEqualTo(new HueGroup("rooms", "lounge", true, false, true, 60.0, "lounge_relax", true,
            35.0, null, true, "00000000-0000-4000-8000-000000000002"));
    }

    @Test
    void aZoneAndAGoneZoneAreRead() {
        HueState state = hue(Bodies.HUE_STATE);

        assertThat(group(state, "bed_zone").kind()).isEqualTo("zones");
        assertThat(group(state, "bed_zone").on()).isFalse();
        assertThat(group(state, "bed_zone").desiredPresent()).isFalse();
        assertThat(group(state, "guest_room").gone()).isTrue();
        assertThat(state.home()).isEqualTo(new HueHome(true, null));
        assertThat(state.groups()).hasSize(3);
    }

    @Test
    void aSceneDesiredIsRead() {
        HueState state = hue("{\"resources\":{\"rooms/lounge\":{\"reported\":{},\"desired\":{\"lighting\":"
            + "{\"activeScene\":\"lounge_relax\"}}}}}");

        HueGroup lounge = group(state, "lounge");
        assertThat(lounge.desiredScene()).isEqualTo("lounge_relax");
        assertThat(lounge.desiredPresent()).isTrue();
        assertThat(lounge.desiredOn()).isNull();
        assertThat(lounge.desiredBrightness()).isNull();
    }

    @Test
    void anAllOffDesiredOnTheBridgeIsNotAGroupsDesired() {
        HueState state = hue("{\"resources\":{\"bridge/home\":{\"reported\":{\"online\":true},\"desired\":"
            + "{\"all-off\":{\"on\":false}},\"pendingCommandId\":\"00000000-0000-4000-8000-000000000003\"}}}");

        assertThat(state.home()).isEqualTo(new HueHome(true, "00000000-0000-4000-8000-000000000003"));
        assertThat(state.groups()).isEmpty();
    }

    @Test
    void aHuePathWithoutAValidKeyAndOtherKindsAreSkipped() {
        HueState state = hue("""
            {"resources":{"rooms":{"reported":{}},"rooms/Bad Key":{"reported":{}},
              "lights/lamp":{"reported":{"online":true}},"bridge/other":{"reported":{"online":true}},
              "household/home":{"reported":{"online":true}},"rooms/ok_key":{"reported":{"online":true}}}}
            """);

        assertThat(state.groups()).extracting(HueGroup::key).containsExactly("ok_key");
        assertThat(state.home()).isEqualTo(HueHome.UNKNOWN);
    }

    @Test
    void aBridgeWithNoStatusResourceIsUnknown() {
        assertThat(hue("{\"resources\":{}}").home()).isEqualTo(HueHome.UNKNOWN);
    }

    @Test
    void wronglyTypedGroupFieldsAreUnknownForThatGroupOnly() {
        HueState state = hue("""
            {"resources":{"rooms/lounge":{"reported":{"online":"yes","on":1,"brightness":"bright",
              "activeScene":[]},"desired":[]},"rooms/bed1":{"reported":{"on":true},"desired":[1]}}}
            """);

        HueGroup lounge = group(state, "lounge");
        assertThat(lounge.online()).isNull();
        assertThat(lounge.on()).isNull();
        assertThat(lounge.brightness()).isNull();
        assertThat(lounge.activeScene()).isNull();
        assertThat(lounge.desiredPresent()).isFalse();
        assertThat(group(state, "bed1").on()).isTrue();
        assertThat(group(state, "bed1").desiredPresent()).as("a non-empty array is not a desired").isFalse();
    }

    @Test
    void anEmptyDesiredObjectIsNotPresent() {
        HueState state = hue("{\"resources\":{\"rooms/lounge\":{\"reported\":{},\"desired\":{}}}}");

        assertThat(group(state, "lounge").desiredPresent()).isFalse();
    }

    @Test
    void theRoomsKeepTheOrderOfTheState() {
        assertThat(sonos(Bodies.SONOS_STATE).rooms()).extracting(SonosRoom::key)
            .containsExactly("lounge", "bed1", "guest_room", "study");
    }
}
