package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.naming.DeviceIds;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.sonos.device.HouseholdIds;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.Track;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.testing.RecordingReports;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The small pure parts of the room package: ids, types, projection, availability, lookups and problems. */
class SmallRoomPartsTest {

    @Test
    void theThreeIdPrefixesHaveFixedVectors() {
        assertThat(FakeIds.player(1).hashed()).isEqualTo("f2e6deebefeb0c70");
        assertThat(HouseholdIds.hashed(FakeIds.HOUSEHOLD_1)).isEqualTo("d7722d9b90c14d2f");
        assertThat(DeviceIds.of("sonos:fv:", "FV:2")).isEqualTo("9c77d587e5521678");
    }

    @ParameterizedTest
    @CsvSource(value = {
        "object.item.audioItem.audioBroadcast,radio",
        "object.item.audioItem.musicTrack,track",
        "object.container.playlistContainer,playlist",
        "object.container.album.musicAlbum,album",
        "object.container.person.musicArtist,artist",
        "object.container.genre,container",
        "object.item.videoItem,other"})
    void aUpnpClassBecomesAFavouriteType(String upnpClass, String type) {
        assertThat(FavouriteTypes.of(upnpClass)).isEqualTo(type);
    }

    @Test
    void noClassIsOther() {
        assertThat(FavouriteTypes.of(null)).isEqualTo("other");
    }

    @Test
    void renamesAreFoundByIdAndNewOrUnchangedEntriesAreNot() {
        Catalogue before = new Catalogue(
            List.of(room("kitchen", "id1"), room("study", "id2")),
            List.of(favourite("jazz", "fv1")), List.of(), List.of());
        Catalogue after = new Catalogue(
            List.of(room("kitchen_new", "id1"), room("study", "id2"), room("attic", "id3")),
            List.of(favourite("jazz_two", "fv1")), List.of(), List.of());

        assertThat(CatalogueDiff.renames(before, after)).containsExactly(
            new CatalogueDiff.Rename("rooms", "kitchen", "kitchen_new"),
            new CatalogueDiff.Rename("favourites", "jazz", "jazz_two"));
        assertThat(CatalogueDiff.renames(before, before)).isEmpty();
    }

    private static Catalogue.RoomEntry room(String key, String id) {
        return new Catalogue.RoomEntry(ResourceKey.of(key), id, FakeIds.player(1), key, null, 60, false, false);
    }

    private static Catalogue.FavouriteEntry favourite(String key, String id) {
        return new Catalogue.FavouriteEntry(ResourceKey.of(key), id, key, "radio", true, "x-sonosapi-stream:1", false);
    }

    @Test
    void anUnresolvedEntryIsLabelledByItsKeyThenItsIdThenItsKind() {
        assertThat(new Catalogue.Unresolved("rooms", "abc", "collision", "den").label()).isEqualTo("rooms/den");
        assertThat(new Catalogue.Unresolved("rooms", "abc", "collision", null).label()).isEqualTo("rooms/abc");
        assertThat(new Catalogue.Unresolved("household", null, "ambiguous", null).label()).isEqualTo("household");
    }

    @Test
    void theCatalogueFindsEntriesByKeyPlayerAndMediaUri() {
        Catalogue catalogue = new Catalogue(List.of(room("kitchen", "id1")), List.of(favourite("jazz", "fv1")),
            List.of(), List.of());

        assertThat(catalogue.room(ResourceKey.of("kitchen"))).isPresent();
        assertThat(catalogue.room(ResourceKey.of("study"))).isEmpty();
        assertThat(catalogue.roomOf(FakeIds.player(1))).isPresent();
        assertThat(catalogue.roomOf(FakeIds.player(2))).isEmpty();
        assertThat(catalogue.favouritesWithUri("x-sonosapi-stream:1")).extracting(entry -> entry.key().value())
            .containsExactly("jazz");
        assertThat(catalogue.favouritesWithUri("x-sonosapi-stream:1?flags=40")).hasSize(1);
        assertThat(catalogue.favouritesWithUri("x-sonosapi-stream:2?flags=40")).isEmpty();
        assertThat(catalogue.favouritesWithUri("other")).isEmpty();
        assertThat(catalogue.favouritesWithUri(null)).isEmpty();
        assertThat(catalogue.rooms().get(0).resource()).isEqualTo(SonosKinds.room(ResourceKey.of("kitchen")));
    }

    @Test
    void theFirstStatesAreTheInitialOnes() {
        assertThat(HomeState.initial().online()).isFalse();
        assertThat(HomeState.initial().discovery()).isEqualTo("none");
        assertThat(RoomState.asleep("id").online()).isFalse();
        assertThat(RoomState.asleep("id").members()).isEmpty();
        assertThat(new Pins(Map.of("a", "b"), Map.of()).rooms()).containsEntry("a", "b");
        assertThat(Pins.NONE.favourites()).isEmpty();
    }

    @Test
    void aReportMergesIntoWhatWasKnown() {
        PlayerParts first = PlayerParts.EMPTY.merge(new PlayerReport(TransportState.PLAYING, "uri",
            SourceKind.RADIO, null, null, null, new TrackState.Present(new Track("t", "a", "al")), 20, false, false));
        PlayerParts kept = first.merge(PlayerReport.empty());
        PlayerParts changed = first.merge(new PlayerReport(TransportState.PAUSED, null, null, null, null, null,
            TrackState.CLEARED, 30, true, true));

        assertThat(kept).isEqualTo(first);
        assertThat(changed.transport()).isEqualTo(TransportState.PAUSED);
        assertThat(changed.avTransportUri()).isEqualTo("uri");
        assertThat(changed.source()).isEqualTo(SourceKind.RADIO);
        assertThat(changed.track()).isNull();
        assertThat(changed.volume()).isEqualTo(30);
        assertThat(changed.muted()).isTrue();
        assertThat(changed.fixedVolume()).isTrue();
    }

    @Test
    void theMediaUriOfAQueueIsItsEnqueuedUriUnlessThatIsBlankOrAbsent() {
        PlayerParts queue = PlayerParts.EMPTY.merge(new PlayerReport(null, "x-rincon-queue:RINCON_00000000000101400#0",
            null, null, null, null, TrackState.ABSENT, null, null, null, null, "x-test:source"));

        assertThat(queue.mediaUri()).isEqualTo("x-test:source");
        assertThat(queue.merge(PlayerReport.empty()).mediaUri()).isEqualTo("x-test:source");
        assertThat(queue.merge(new PlayerReport(null, null, null, null, null, null, TrackState.ABSENT, null, null,
            null, null, " ")).mediaUri()).isNull();
        assertThat(PlayerParts.EMPTY.merge(new PlayerReport(null, "x-test:direct", null, null, null, null,
            TrackState.ABSENT, null, null, null, null, "x-test:ignored")).mediaUri()).isEqualTo("x-test:direct");
    }

    @Test
    void theLookupFindsARoomAndRefusesAnythingElseWith404() {
        RecordingReports sink = new RecordingReports();
        FakeSonos sonos = new FakeSonos();
        RoomStates states = new RoomStates(sonos, sink, TestSettings.defaults(), StateLock.plain());
        sonos.addListener(states);
        states.start();
        sonos.publish(Topologies.of(1, 1));
        RoomLookup lookup = new RoomLookup(states);

        assertThat(lookup.find("room_1").player()).isEqualTo(FakeIds.player(1));
        for (String bad : new String[] {"room_2", "Not Valid", "", "1room"}) {
            assertThatThrownBy(() -> lookup.find(bad)).isInstanceOf(CommandRejectedException.class)
                .satisfies(e -> assertThat(((CommandRejectedException) e).problem().type())
                    .isEqualTo(ProblemType.UNKNOWN_RESOURCE));
        }
    }

    @Test
    void theProblemsCarryTheirTypesAndReasons() {
        assertThat(SonosProblems.householdOffline().problem().type()).isEqualTo(ProblemType.DEVICE_OFFLINE);
        assertThat(SonosProblems.householdApiDisabled().problem().type()).isEqualTo(ProblemType.API_DISABLED);
        assertThat(SonosProblems.roomApiDisabled().problem().type()).isEqualTo(ProblemType.API_DISABLED);
        assertThat(SonosProblems.roomOffline("why").problem().detail()).isEqualTo("why");
        assertThat(SonosProblems.unknownRoom().problem().type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
        assertThat(SonosProblems.invalid("bad").problem().type()).isEqualTo(ProblemType.INVALID_REQUEST);
        Problem conflict = SonosProblems.conflict("detail", "fixed-volume");
        assertThat(conflict.type()).isEqualTo(ProblemType.CONFLICT);
        assertThat(conflict.extensions()).containsEntry("reason", "fixed-volume");
    }

    @Test
    void theCatalogueBodyNamesTheCoordinatorOfEachRoomAndLeavesOutWhatIsNull() {
        Catalogue catalogue = new Catalogue(
            List.of(new Catalogue.RoomEntry(ResourceKey.of("kitchen"), "id1", FakeIds.player(1), "Kitchen", "One",
                60, false, true), new Catalogue.RoomEntry(ResourceKey.of("study"), "id2", FakeIds.player(2), "Study",
                null, 40, false, false)),
            List.of(favourite("jazz", "fv1")), List.of(new Catalogue.HouseholdEntry("hh", 2, true)),
            List.of(new Catalogue.Unresolved("rooms", "x", "collision", null)));

        CatalogueBody grouped = CatalogueBody.of(catalogue, Topologies.grouped(1, 1, 2));
        CatalogueBody unknown = CatalogueBody.of(catalogue, null);
        assertThat(unknown.items()).extracting(CatalogueBody.PlayableBody::provider)
            .containsExactly("apple-music", "global-player");
        assertThat(unknown.items().get(1).types()).containsExactly("station");

        assertThat(grouped.rooms()).extracting(CatalogueBody.RoomBody::coordinator).containsExactly("kitchen",
            "kitchen");
        assertThat(grouped.rooms().get(1).volumeCap()).isEqualTo(40);
        assertThat(unknown.rooms()).extracting(CatalogueBody.RoomBody::coordinator).containsOnlyNulls();
        assertThat(grouped.favourites().get(0)).isEqualTo(new CatalogueBody.FavouriteBody("jazz", "fv1", "jazz",
            "radio", true, false, null, null));
        assertThat(grouped.rooms()).extracting(CatalogueBody.RoomBody::pinned).containsExactly(true, false);
        assertThat(grouped.households()).containsExactly(new CatalogueBody.HouseholdBody("hh", 2, true));
        assertThat(grouped.unresolved()).containsExactly(new CatalogueBody.UnresolvedBody("rooms", "x",
            "collision", null));
    }
}
