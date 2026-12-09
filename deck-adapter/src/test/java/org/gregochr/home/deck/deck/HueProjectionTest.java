package org.gregochr.home.deck.deck;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.gregochr.home.deck.events.HueGroupView;
import org.gregochr.home.deck.events.HueHomeView;
import org.gregochr.home.deck.events.View;
import org.gregochr.home.deck.testing.Layouts;
import org.junit.jupiter.api.Test;

/** Every row of the Hue half of STEP-5 5b's value tables. */
class HueProjectionTest {

    private final VariableProjector projector = new VariableProjector(Layouts.sample());

    private static HueGroupView lit(double brightness) {
        return new HueGroupView(true, false, true, brightness, null, null, null, null, false);
    }

    private static HueGroupView dark() {
        return new HueGroupView(true, false, false, 0.0, null, null, null, null, false);
    }

    private static HueGroupView withScene(boolean on, String reported) {
        return new HueGroupView(true, false, on, 50.0, reported, null, null, null, false);
    }

    private Map<String, String> project(String path, View view) {
        Map<String, View> views = new HashMap<>();
        views.put(path, view);
        return projector.hue(views);
    }

    private Map<String, String> room(HueGroupView view) {
        return project("rooms/lounge", view);
    }

    @Test
    void theProjectionHasExactlyTheHueVariablesOfTheLayout() {
        assertThat(projector.hue(Map.of()).keySet()).containsExactly("hue_online", "hue_room_lounge_on",
            "hue_room_lounge_brightness", "hue_zone_guest_room_on", "hue_zone_guest_room_brightness",
            "hue_scene_lounge_relax_active", "hue_scene_guest_room_relax_active");
    }

    @Test
    void theBridgeIsOnlineOnlyWhenItsHomeResourceSaysSo() {
        assertThat(project("bridge/home", new HueHomeView(true))).containsEntry("hue_online", "1");
        assertThat(project("bridge/home", new HueHomeView(false))).containsEntry("hue_online", "0");
        assertThat(project("bridge/home", HueHomeView.UNKNOWN)).containsEntry("hue_online", "0");
        assertThat(projector.hue(Map.of())).containsEntry("hue_online", "0");
    }

    @Test
    void aLitRoomShowsOnAndItsBrightnessRoundedHalfUp() {
        assertThat(room(lit(40.5))).containsEntry("hue_room_lounge_on", "1")
            .containsEntry("hue_room_lounge_brightness", "41");
        assertThat(room(lit(40.49))).containsEntry("hue_room_lounge_brightness", "40");
    }

    @Test
    void aDarkRoomShowsOffAndBrightnessZero() {
        assertThat(room(dark())).containsEntry("hue_room_lounge_on", "0")
            .containsEntry("hue_room_lounge_brightness", "0");
    }

    @Test
    void aZoneIsProjectedLikeARoomUnderItsOwnNames() {
        Map<String, String> values = project("zones/guest_room", lit(70.0));

        assertThat(values).containsEntry("hue_zone_guest_room_on", "1")
            .containsEntry("hue_zone_guest_room_brightness", "70").containsEntry("hue_room_lounge_on", "0");
    }

    @Test
    void theDesiredFamilyIsShownBeforeTheReportedValues() {
        HueGroupView pendingOff = new HueGroupView(true, false, true, 80.0, null, false, null, null, true);
        HueGroupView pendingBrightness = new HueGroupView(true, false, true, 10.0, null, true, 70.0, null, true);

        assertThat(room(pendingOff)).containsEntry("hue_room_lounge_on", "0")
            .containsEntry("hue_room_lounge_brightness", "0");
        assertThat(room(pendingBrightness)).containsEntry("hue_room_lounge_on", "1")
            .containsEntry("hue_room_lounge_brightness", "70");
    }

    @Test
    void aDesiredOnWithNoBrightnessLeavesTheReportedBrightness() {
        HueGroupView turningOn = new HueGroupView(true, false, false, 0.0, null, true, null, null, true);
        HueGroupView alreadyOn = new HueGroupView(true, false, true, 33.0, null, true, null, null, true);

        assertThat(room(turningOn)).containsEntry("hue_room_lounge_on", "1")
            .containsEntry("hue_room_lounge_brightness", "0");
        assertThat(room(alreadyOn)).containsEntry("hue_room_lounge_brightness", "33");
    }

    @Test
    void aDesiredFamilyWithOnlyABrightnessLeavesTheReportedOn() {
        HueGroupView dimming = new HueGroupView(true, false, true, 90.0, null, null, 20.0, null, true);

        assertThat(room(dimming)).containsEntry("hue_room_lounge_on", "1")
            .containsEntry("hue_room_lounge_brightness", "20");
    }

    @Test
    void anOfflineGoneOrUnknownGroupIsOffWithNoBrightness() {
        HueGroupView offline = new HueGroupView(false, false, true, 50.0, null, null, null, null, false);
        HueGroupView gone = new HueGroupView(true, true, true, 50.0, null, null, null, null, false);
        HueGroupView noReport = new HueGroupView(null, false, true, 50.0, null, null, null, null, false);

        for (HueGroupView view : List.of(offline, gone, noReport, HueGroupView.UNKNOWN)) {
            assertThat(room(view)).containsEntry("hue_room_lounge_on", "0")
                .containsEntry("hue_room_lounge_brightness", "");
        }
        assertThat(projector.hue(Map.of())).containsEntry("hue_room_lounge_on", "0")
            .containsEntry("hue_room_lounge_brightness", "");
    }

    @Test
    void aDesiredOnDoesNotMakeAnOfflineGroupLookOn() {
        HueGroupView offline = new HueGroupView(false, false, false, 0.0, null, true, 60.0, null, true);

        assertThat(room(offline)).containsEntry("hue_room_lounge_on", "0")
            .containsEntry("hue_room_lounge_brightness", "");
    }

    @Test
    void anOnThatIsUnknownGivesOffAndNoBrightness() {
        HueGroupView unknownOn = new HueGroupView(true, false, null, 50.0, null, null, null, null, false);

        assertThat(room(unknownOn)).containsEntry("hue_room_lounge_on", "0")
            .containsEntry("hue_room_lounge_brightness", "");
    }

    @Test
    void aLitGroupWithNoBrightnessAnywhereShowsNone() {
        HueGroupView noLevel = new HueGroupView(true, false, true, null, null, null, null, null, false);

        assertThat(room(noLevel)).containsEntry("hue_room_lounge_on", "1")
            .containsEntry("hue_room_lounge_brightness", "");
    }

    @Test
    void aBrightnessOutsideZeroToOneHundredIsHeldThere() {
        assertThat(room(lit(180.0))).containsEntry("hue_room_lounge_brightness", "100");
        assertThat(room(lit(-3.0))).containsEntry("hue_room_lounge_brightness", "0");
    }

    @Test
    void aSceneIsActiveWhenALitOnlineRoomReportsIt() {
        assertThat(room(withScene(true, "lounge_relax"))).containsEntry("hue_scene_lounge_relax_active", "1")
            .containsEntry("hue_scene_guest_room_relax_active", "0");
    }

    @Test
    void aSceneIsActiveWhenAZoneShowsIt() {
        assertThat(project("zones/guest_room", withScene(true, "guest_room_relax")))
            .containsEntry("hue_scene_guest_room_relax_active", "1");
    }

    @Test
    void aSceneOfAGroupTheDeckDoesNotShowStillCounts() {
        assertThat(project("rooms/bed1", withScene(true, "lounge_relax")))
            .containsEntry("hue_scene_lounge_relax_active", "1");
    }

    @Test
    void aSceneInAnOffRoomIsNotActive() {
        assertThat(room(withScene(false, "lounge_relax"))).containsEntry("hue_scene_lounge_relax_active", "0");
    }

    @Test
    void aSceneInAnOfflineOrGoneRoomIsNotActive() {
        HueGroupView offline = new HueGroupView(false, false, true, 50.0, "lounge_relax", null, null, null, false);
        HueGroupView gone = new HueGroupView(true, true, true, 50.0, "lounge_relax", null, null, null, false);

        assertThat(room(offline)).containsEntry("hue_scene_lounge_relax_active", "0");
        assertThat(room(gone)).containsEntry("hue_scene_lounge_relax_active", "0");
    }

    @Test
    void aReportedSceneIsClearedByAPendingManualBrightnessChange() {
        HueGroupView manual = new HueGroupView(true, false, true, 50.0, "lounge_relax", true, 30.0, null, true);

        assertThat(room(manual)).containsEntry("hue_scene_lounge_relax_active", "0");
    }

    @Test
    void aDesiredSceneIsShownBeforeTheReportedOne() {
        HueGroupView recalling = new HueGroupView(true, false, true, 50.0, "guest_room_relax", true, null,
            "lounge_relax", true);

        assertThat(room(recalling)).containsEntry("hue_scene_lounge_relax_active", "1")
            .containsEntry("hue_scene_guest_room_relax_active", "0");
    }

    @Test
    void aGroupWithNoDesiredFamilyFallsBackToTheReportedScene() {
        HueGroupView reportedOnly = new HueGroupView(true, false, true, 50.0, "lounge_relax", null, null, null,
            false);

        assertThat(room(reportedOnly)).containsEntry("hue_scene_lounge_relax_active", "1");
    }

    @Test
    void aSceneIsOnlyActiveForTheGroupThatShowsItNotForAnotherSceneKey() {
        assertThat(room(withScene(true, "something_else"))).containsEntry("hue_scene_lounge_relax_active", "0")
            .containsEntry("hue_scene_guest_room_relax_active", "0");
    }

    @Test
    void aViewThatIsNotAGroupUnderARoomKeyIsIgnored() {
        Map<String, View> views = new HashMap<>();
        views.put("rooms/odd", new HueHomeView(true));

        assertThat(projector.hue(views)).containsEntry("hue_scene_lounge_relax_active", "0");
    }

    @Test
    void aSceneShownByAViewThatIsNotAGroupIsIgnored() {
        Map<String, View> views = new HashMap<>();
        views.put("bridge/home", new HueHomeView(true));
        views.put("lights/one", withScene(true, "lounge_relax"));

        assertThat(projector.hue(views)).containsEntry("hue_scene_lounge_relax_active", "0");
    }
}
