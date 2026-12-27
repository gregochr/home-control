package org.gregochr.home.deck.deck;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.gregochr.home.deck.events.SonosHomeView;
import org.gregochr.home.deck.events.SonosRoomView;
import org.gregochr.home.deck.events.View;
import org.gregochr.home.deck.testing.Layouts;
import org.gregochr.home.platform.core.media.MusicItem;
import org.junit.jupiter.api.Test;

/** Every row of the Sonos half of STEP-5 5b's value tables. */
class SonosProjectionTest {

    private static final String BAND_SONG = "Band – Song";
    private static final MusicItem ALBUM =
        new MusicItem(MusicItem.Provider.APPLE_MUSIC, MusicItem.Type.ALBUM, "1234567890");

    private final VariableProjector projector = new VariableProjector(Layouts.sample());

    private static SonosRoomView room(String playback, Integer volume, List<String> members) {
        return new SonosRoomView(true, false, playback, volume, false, members, null, null, null, null, null, null,
            null,
            null, null);
    }

    private Map<String, String> project(SonosRoomView view) {
        return projector.sonos(Map.of("rooms/lounge", view));
    }

    @Test
    void theProjectionHasExactlyTheSonosVariablesOfTheLayout() {
        assertThat(projector.sonos(Map.of()).keySet()).containsExactly("sonos_online", "sonos_room_lounge_online",
            "sonos_room_lounge_playing", "sonos_room_lounge_grouped", "sonos_room_lounge_muted",
            "sonos_room_lounge_volume", "sonos_room_lounge_track", "sonos_room_lounge_favourite",
            "sonos_room_lounge_item", "sonos_room_bed1_online", "sonos_room_bed1_playing", "sonos_room_bed1_grouped",
            "sonos_room_bed1_muted", "sonos_room_bed1_volume", "sonos_room_bed1_track",
            "sonos_room_bed1_favourite", "sonos_room_bed1_item");
    }

    @Test
    void theHouseholdIsOnlineOnlyWhenItsHomeResourceSaysSo() {
        assertThat(projector.sonos(Map.of("household/home", new SonosHomeView(true))))
            .containsEntry("sonos_online", "1");
        assertThat(projector.sonos(Map.of("household/home", new SonosHomeView(false))))
            .containsEntry("sonos_online", "0");
        assertThat(projector.sonos(Map.of("household/home", SonosHomeView.UNKNOWN)))
            .containsEntry("sonos_online", "0");
        assertThat(projector.sonos(Map.of())).containsEntry("sonos_online", "0");
    }

    @Test
    void aRoomLoadedWithAnItemShowsItAsProviderTypeAndId() {
        SonosRoomView queued = new SonosRoomView(true, false, "PAUSED", 5, false, null, null, null, null, null,
            ALBUM, null, null, null, null);

        assertThat(project(queued)).containsEntry("sonos_room_lounge_item", "apple-music:album:1234567890");
        assertThat(project(room("PAUSED", 5, null))).containsEntry("sonos_room_lounge_item", "");
    }

    @Test
    void aMissingRoomIsUnknownNotAnError() {
        Map<String, String> values = projector.sonos(Map.of());

        assertThat(values).containsEntry("sonos_room_lounge_online", "0")
            .containsEntry("sonos_room_lounge_playing", "0").containsEntry("sonos_room_lounge_grouped", "0")
            .containsEntry("sonos_room_lounge_muted", "0").containsEntry("sonos_room_lounge_volume", "")
            .containsEntry("sonos_room_lounge_track", "")
            .containsEntry("sonos_room_lounge_favourite", "")
            .containsEntry("sonos_room_lounge_item", "");
    }

    @Test
    void aPlayingRoomShowsOnlinePlayingAndItsVolume() {
        assertThat(project(room("PLAYING", 20, List.of("lounge")))).containsEntry("sonos_room_lounge_online", "1")
            .containsEntry("sonos_room_lounge_playing", "1").containsEntry("sonos_room_lounge_volume", "20")
            .containsEntry("sonos_room_lounge_grouped", "0");
    }

    @Test
    void aTransitioningRoomCountsAsPlayingAsPlaypauseDoes() {
        assertThat(project(room("TRANSITIONING", 5, null))).containsEntry("sonos_room_lounge_playing", "1");
    }

    @Test
    void otherPlaybackStatesAreNotPlaying() {
        for (String playback : new String[] {"PAUSED", "STOPPED", "NO_MEDIA", null}) {
            assertThat(project(room(playback, 5, null))).as(String.valueOf(playback))
                .containsEntry("sonos_room_lounge_playing", "0");
        }
    }

    @Test
    void anOfflineOrGoneRoomShowsNothingButZeroAndEmpty() {
        SonosRoomView offline = new SonosRoomView(false, false, "PLAYING", 20, false, List.of("a", "b"), "Song",
            "Band", "Stream", "radio_one", ALBUM, null, null, null, null);
        SonosRoomView gone = new SonosRoomView(true, true, "PLAYING", 20, false, List.of("a", "b"), "Song", "Band",
            "Stream", "radio_one", ALBUM, null, null, null, null);

        for (SonosRoomView view : List.of(offline, gone)) {
            assertThat(project(view)).containsEntry("sonos_room_lounge_online", "0")
                .containsEntry("sonos_room_lounge_playing", "0").containsEntry("sonos_room_lounge_grouped", "0")
                .containsEntry("sonos_room_lounge_muted", "0").containsEntry("sonos_room_lounge_volume", "")
                .containsEntry("sonos_room_lounge_track", "")
                .containsEntry("sonos_room_lounge_favourite", "")
                .containsEntry("sonos_room_lounge_item", "");
        }
    }

    @Test
    void aRoomWithMoreThanOneMemberIsGrouped() {
        assertThat(project(room("PAUSED", 5, List.of("lounge", "bed1"))))
            .containsEntry("sonos_room_lounge_grouped", "1");
        assertThat(project(room("PAUSED", 5, List.of("lounge")))).containsEntry("sonos_room_lounge_grouped", "0");
        assertThat(project(room("PAUSED", 5, List.of()))).containsEntry("sonos_room_lounge_grouped", "0");
    }

    @Test
    void theDesiredMembersAreShownBeforeTheReportedOnes() {
        SonosRoomView joining = new SonosRoomView(true, false, "PAUSED", 5, false, List.of("lounge"), null, null,
            null, null, null, null, List.of("lounge", "bed1"), null, null);
        SonosRoomView leaving = new SonosRoomView(true, false, "PAUSED", 5, false, List.of("lounge", "bed1"), null,
            null, null, null, null, null, List.of("lounge"), null, null);

        assertThat(project(joining)).containsEntry("sonos_room_lounge_grouped", "1");
        assertThat(project(leaving)).containsEntry("sonos_room_lounge_grouped", "0");
    }

    @Test
    void theDesiredVolumeIsShownBeforeTheReportedOne() {
        SonosRoomView turningUp = new SonosRoomView(true, false, "PLAYING", 20, false, null, null, null, null, null,
            null, 35,
            null, null, null);

        assertThat(project(turningUp)).containsEntry("sonos_room_lounge_volume", "35");
    }

    @Test
    void aFixedVolumeRoomOrOneWithNoVolumeShowsNone() {
        SonosRoomView fixed = new SonosRoomView(true, false, "PLAYING", 100, true, null, null, null, null, null,
            null, 35,
            null, null, null);
        SonosRoomView none = new SonosRoomView(true, false, "PLAYING", null, null, null, null, null, null, null, null,
            null, null, null, null);

        assertThat(project(fixed)).containsEntry("sonos_room_lounge_volume", "");
        assertThat(project(none)).containsEntry("sonos_room_lounge_volume", "");
    }

    @Test
    void aVolumeOutsideZeroToOneHundredIsHeldThere() {
        assertThat(project(room("PLAYING", 120, null))).containsEntry("sonos_room_lounge_volume", "100");
        assertThat(project(room("PLAYING", -4, null))).containsEntry("sonos_room_lounge_volume", "0");
    }

    private static SonosRoomView mutedAs(Boolean online, boolean gone, Boolean reported, Boolean desired) {
        return new SonosRoomView(online, gone, "PLAYING", 20, false, null, null, null, null, null, null, null, null,
            reported, desired);
    }

    @Test
    void aReportedMuteShowsAsOneAndAnUnmutedOrUnknownRoomAsZero() {
        assertThat(project(mutedAs(true, false, true, null))).containsEntry("sonos_room_lounge_muted", "1");
        assertThat(project(mutedAs(true, false, false, null))).containsEntry("sonos_room_lounge_muted", "0");
        assertThat(project(mutedAs(true, false, null, null))).containsEntry("sonos_room_lounge_muted", "0");
    }

    @Test
    void theDesiredMuteIsShownBeforeTheReportedOneInBothDirections() {
        assertThat(project(mutedAs(true, false, false, true))).containsEntry("sonos_room_lounge_muted", "1");
        assertThat(project(mutedAs(true, false, true, false))).containsEntry("sonos_room_lounge_muted", "0");
    }

    @Test
    void aMuteIsShownOnlyWhileTheRoomIsUsable() {
        assertThat(project(mutedAs(false, false, true, true))).containsEntry("sonos_room_lounge_muted", "0");
        assertThat(project(mutedAs(null, false, true, true))).containsEntry("sonos_room_lounge_muted", "0");
        assertThat(project(mutedAs(true, true, true, true))).containsEntry("sonos_room_lounge_muted", "0");
        assertThat(projector.sonos(Map.of())).containsEntry("sonos_room_lounge_muted", "0");
    }

    private static SonosRoomView tracked(String title, String artist, String stream) {
        return new SonosRoomView(true, false, "PLAYING", 5, false, null, title, artist, stream, null, null, null, null,
            null, null);
    }

    @Test
    void theTrackIsArtistDashTitleWhenBothExist() {
        assertThat(project(tracked("Song", "Band", "Stream"))).containsEntry("sonos_room_lounge_track", BAND_SONG);
    }

    @Test
    void theTrackIsTheTitleAloneWhenThereIsNoArtist() {
        assertThat(project(tracked("Song", null, "Stream"))).containsEntry("sonos_room_lounge_track", "Song");
        assertThat(project(tracked("Song", "  ", "Stream"))).containsEntry("sonos_room_lounge_track", "Song");
    }

    @Test
    void theTrackIsTheStreamTitleWhenThereIsNoTitle() {
        assertThat(project(tracked(null, "Band", "Stream"))).containsEntry("sonos_room_lounge_track", "Stream");
        assertThat(project(tracked("", null, "Stream"))).containsEntry("sonos_room_lounge_track", "Stream");
    }

    @Test
    void theTrackIsEmptyWhenNothingIsKnown() {
        assertThat(project(tracked(null, null, null))).containsEntry("sonos_room_lounge_track", "");
    }

    @Test
    void aComposedTrackIsSanitisedAndCutAsAWhole() {
        String artist = "A".repeat(30);
        String title = "T".repeat(30);

        Map<String, String> cut = project(tracked(title, artist, null));
        Map<String, String> injected = project(tracked("x$(custom:y)", "Band", null));

        assertThat(cut.get("sonos_room_lounge_track")).hasSize(40)
            .isEqualTo((artist + " – " + title).substring(0, 40));
        assertThat(injected.get("sonos_room_lounge_track")).doesNotContain("$(");
    }

    @Test
    void aViewThatIsNotARoomUnderARoomPathIsUnknown() {
        View wrongKind = new SonosHomeView(true);

        assertThat(projector.sonos(Map.of("rooms/lounge", wrongKind))).containsEntry("sonos_room_lounge_online",
            "0");
    }

    private static SonosRoomView loadedWith(Boolean online, boolean gone, String favourite) {
        return new SonosRoomView(online, gone, "PAUSED", 5, false, null, null, null, null, favourite, null, null, null,
            null, null);
    }

    @Test
    void theFavouriteIsTheRoomsReportedKeyAndOnlyWhileTheRoomIsUsable() {
        assertThat(project(loadedWith(true, false, "radio_one"))).containsEntry("sonos_room_lounge_favourite",
            "radio_one");
        assertThat(project(loadedWith(false, false, "radio_one"))).containsEntry("sonos_room_lounge_favourite", "");
        assertThat(project(loadedWith(null, false, "radio_one"))).containsEntry("sonos_room_lounge_favourite", "");
        assertThat(project(loadedWith(true, true, "radio_one"))).containsEntry("sonos_room_lounge_favourite", "");
    }

    @Test
    void noFavouriteAnUnknownRoomOrAnUnusableKeyGivesAnEmptyVariable() {
        assertThat(project(loadedWith(true, false, null))).containsEntry("sonos_room_lounge_favourite", "");
        assertThat(project(loadedWith(true, false, ""))).containsEntry("sonos_room_lounge_favourite", "");
        assertThat(project(loadedWith(true, false, "Radio One"))).containsEntry("sonos_room_lounge_favourite", "");
        assertThat(project(loadedWith(true, false, "$(custom:x)"))).containsEntry("sonos_room_lounge_favourite", "");
        assertThat(projector.sonos(Map.of())).containsEntry("sonos_room_lounge_favourite", "");
    }
}
