package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.gregochr.home.sonos.device.ArtRules;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.naming.DeviceIds;
import org.gregochr.home.sonos.device.Discovery;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.HouseholdChoice;
import org.gregochr.home.sonos.device.HouseholdIds;
import org.gregochr.home.sonos.device.HouseholdStatus;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.VanishedDevice;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

/** Keys, ids, pins, caps, favourites, households and what stays unresolved. */
class CatalogueBuilderTest {

    private static final HouseholdStatus FOUND = new HouseholdStatus(Discovery.SSDP, HouseholdChoice.CHOSEN,
        List.of(), null, 0, false, false);

    private static CatalogueBuilder.Inputs inputs(Topology topology, List<Favourite> favourites,
                                                  Map<PlayerId, String> models, HouseholdStatus household,
                                                  Catalogue previous) {
        return new CatalogueBuilder.Inputs(topology, favourites, models, household, previous,
            ArtIds.random(ArtRules.defaults()));
    }

    private static Topology rooms(String... names) {
        List<Player> players = new ArrayList<>();
        for (int i = 0; i < names.length; i++) {
            players.add(new Player(FakeIds.player(i + 1), names[i], Topologies.of(1, i + 1).players().get(0)
                .address(), 1));
        }
        return new Topology(players, List.of(), List.of(), List.of(), 1);
    }

    private static Favourite favourite(String id, String title, String metadataClass) {
        return new Favourite(id, title, FavouriteType.INSTANT_PLAY, "x-sonosapi-stream:" + id, "<DIDL/>",
            metadataClass);
    }

    private static Catalogue build(CatalogueBuilder.Inputs inputs) {
        return CatalogueBuilder.build(inputs, TestSettings.defaults());
    }

    @Test
    void roomsGetKeysFromTheirNamesAndAreSortedByKey() {
        Catalogue catalogue = build(inputs(rooms("Living Room", "Kitchen"), List.of(), Map.of(), FOUND,
            Catalogue.EMPTY));

        assertThat(catalogue.rooms()).extracting(room -> room.key().value()).containsExactly("kitchen",
            "living_room");
        assertThat(catalogue.rooms().get(0).name()).isEqualTo("Kitchen");
        assertThat(catalogue.rooms().get(0).id()).isEqualTo(FakeIds.player(2).hashed());
        assertThat(catalogue.rooms().get(0).volumeCap()).isEqualTo(60);
        assertThat(catalogue.rooms().get(0).sleeping()).isFalse();
    }

    @Test
    void aModelIsShownOnceItHasBeenRead() {
        Catalogue catalogue = build(inputs(rooms("Kitchen"), List.of(), Map.of(FakeIds.player(1), "One"), FOUND,
            Catalogue.EMPTY));

        assertThat(catalogue.rooms().get(0).model()).isEqualTo("One");
        assertThat(build(inputs(rooms("Kitchen"), List.of(), Map.of(), FOUND, Catalogue.EMPTY)).rooms().get(0)
            .model()).isNull();
    }

    @Test
    void noTopologyMeansNoRooms() {
        assertThat(build(inputs(null, List.of(), Map.of(), FOUND, Catalogue.EMPTY)).rooms()).isEmpty();
    }

    @Test
    void aPerRoomCapReplacesTheGlobalOne() {
        SonosSettings settings = TestSettings.volumes(3, 60, Map.of("kitchen", 25));

        Catalogue catalogue = CatalogueBuilder.build(inputs(rooms("Kitchen", "Study"), List.of(), Map.of(), FOUND,
            Catalogue.EMPTY), settings);

        assertThat(catalogue.rooms()).extracting(Catalogue.RoomEntry::volumeCap).containsExactly(25, 60);
    }

    @Test
    void twoRoomsWithTheSameDerivedKeyAreBothUnresolved() {
        Catalogue catalogue = build(inputs(rooms("Den", "den"), List.of(), Map.of(), FOUND, Catalogue.EMPTY));

        assertThat(catalogue.rooms()).isEmpty();
        assertThat(catalogue.unresolved()).extracting(Catalogue.Unresolved::reason)
            .containsExactly("collision", "collision");
        assertThat(catalogue.unresolved()).extracting(Catalogue.Unresolved::kind).containsOnly("rooms");
    }

    @Test
    void aNameWithNoUsableKeyIsUnresolved() {
        Catalogue catalogue = build(inputs(rooms("!!!"), List.of(), Map.of(), FOUND, Catalogue.EMPTY));

        assertThat(catalogue.unresolved()).extracting(Catalogue.Unresolved::reason).containsExactly("no-key");
    }

    @Test
    void aPinBeatsTheDerivedKeyAndResolvesACollision() {
        SonosSettings settings = TestSettings.pinned(Map.of("kitchen_one", FakeIds.player(1).hashed()), Map.of());

        Catalogue catalogue = CatalogueBuilder.build(inputs(rooms("Kitchen", "Kitchen"), List.of(), Map.of(),
            FOUND, Catalogue.EMPTY), settings);

        assertThat(catalogue.rooms()).extracting(room -> room.key().value()).containsExactly("kitchen",
            "kitchen_one");
        assertThat(catalogue.unresolved()).isEmpty();
    }

    @Test
    void aDerivedKeyThatAPinHasClaimedIsACollision() {
        SonosSettings settings = TestSettings.pinned(Map.of("kitchen", FakeIds.player(1).hashed()), Map.of());

        Catalogue catalogue = CatalogueBuilder.build(inputs(rooms("Study", "Kitchen"), List.of(), Map.of(), FOUND,
            Catalogue.EMPTY), settings);

        assertThat(catalogue.rooms()).extracting(room -> room.key().value()).containsExactly("kitchen");
        assertThat(catalogue.unresolved()).extracting(Catalogue.Unresolved::reason).containsExactly("collision");
    }

    @Test
    void aPinThatMatchesNothingIsUnresolvedWithItsKey() {
        SonosSettings settings = TestSettings.pinned(Map.of("attic", "0123456789abcdef"), Map.of());

        Catalogue catalogue = CatalogueBuilder.build(inputs(rooms("Kitchen"), List.of(), Map.of(), FOUND,
            Catalogue.EMPTY), settings);

        assertThat(catalogue.unresolved()).containsExactly(new Catalogue.Unresolved("rooms", "0123456789abcdef",
            "pin-unmatched", "attic"));
    }

    @Test
    void aSleepingPortableKeepsItsKeyFromTheCatalogueBefore() {
        Catalogue before = build(inputs(rooms("Kitchen", "Move"), List.of(), Map.of(), FOUND, Catalogue.EMPTY));
        Topology visible = rooms("Kitchen");
        Topology asleep = new Topology(visible.players(), List.of(), List.of(), List.of(
            new VanishedDevice(FakeIds.player(2), VanishedDevice.SLEEPING_REASON)), 2);

        Catalogue after = build(inputs(asleep, List.of(), Map.of(), FOUND, before));

        assertThat(after.rooms()).extracting(room -> room.key().value()).containsExactly("kitchen", "move");
        assertThat(after.room(ResourceKey.of("move")).orElseThrow().sleeping()).isTrue();
        assertThat(after.room(ResourceKey.of("move")).orElseThrow().id()).isEqualTo(FakeIds.player(2).hashed());
    }

    @Test
    void aPinnedSleepingPortableIsRegisteredAfterARestartFromItsPinnedKey() {
        Topology visible = rooms("Kitchen");
        Topology asleep = new Topology(visible.players(), List.of(), List.of(), List.of(
            new VanishedDevice(FakeIds.player(2), VanishedDevice.SLEEPING_REASON)), 2);
        SonosSettings pinned = TestSettings.pinned(Map.of("move", FakeIds.player(2).hashed()), Map.of());

        Catalogue after = CatalogueBuilder.build(inputs(asleep, List.of(), Map.of(FakeIds.player(2), "Move"), FOUND,
            Catalogue.EMPTY), pinned);

        Catalogue.RoomEntry move = after.room(ResourceKey.of("move")).orElseThrow();
        assertThat(move.sleeping()).isTrue();
        assertThat(move.name()).isEqualTo("move");
        assertThat(move.model()).isEqualTo("Move");
        assertThat(move.player()).isEqualTo(FakeIds.player(2));
        assertThat(move.id()).isEqualTo(FakeIds.player(2).hashed());
        assertThat(move.volumeCap()).isEqualTo(60);
        assertThat(after.unresolved()).isEmpty();
    }

    @Test
    void anUnpinnedSleepingPortableIsNotRegisteredAfterARestart() {
        Topology visible = rooms("Kitchen");
        Topology asleep = new Topology(visible.players(), List.of(), List.of(), List.of(
            new VanishedDevice(FakeIds.player(2), VanishedDevice.SLEEPING_REASON)), 2);

        Catalogue after = build(inputs(asleep, List.of(), Map.of(), FOUND, Catalogue.EMPTY));

        assertThat(after.rooms()).extracting(room -> room.key().value()).containsExactly("kitchen");
    }

    @Test
    void aPinnedPortableThatLeftForAnotherReasonOrIsAwakeIsNotSleeping() {
        SonosSettings pinned = TestSettings.pinned(Map.of("move", FakeIds.player(2).hashed()), Map.of());
        Topology visible = rooms("Kitchen");
        Topology left = new Topology(visible.players(), List.of(), List.of(), List.of(
            new VanishedDevice(FakeIds.player(2), "left")), 2);

        Catalogue gone = CatalogueBuilder.build(inputs(left, List.of(), Map.of(), FOUND, Catalogue.EMPTY), pinned);
        Catalogue awake = CatalogueBuilder.build(inputs(rooms("Kitchen", "Move"), List.of(), Map.of(), FOUND,
            Catalogue.EMPTY), pinned);

        assertThat(gone.rooms()).extracting(room -> room.key().value()).containsExactly("kitchen");
        assertThat(awake.rooms()).extracting(Catalogue.RoomEntry::sleeping).containsExactly(false, false);
    }

    @Test
    void onlyThePinnedOneOfSeveralSleepingPortablesIsRegisteredAndAVisiblePinnedOneStaysAwake() {
        SonosSettings pinned = TestSettings.pinned(Map.of("move", FakeIds.player(2).hashed(),
            "roam", FakeIds.player(4).hashed()), Map.of());
        Topology visible = rooms("Kitchen", "Move");
        Topology mixed = new Topology(visible.players(), List.of(), List.of(), List.of(
            new VanishedDevice(FakeIds.player(3), VanishedDevice.SLEEPING_REASON),
            new VanishedDevice(FakeIds.player(2), VanishedDevice.SLEEPING_REASON),
            new VanishedDevice(FakeIds.player(4), VanishedDevice.SLEEPING_REASON)), 2);

        Catalogue after = CatalogueBuilder.build(inputs(mixed, List.of(), Map.of(), FOUND, Catalogue.EMPTY), pinned);

        assertThat(after.rooms()).extracting(room -> room.key().value(), Catalogue.RoomEntry::sleeping)
            .containsExactly(tuple("kitchen", false), tuple("move", false), tuple("roam", true));
    }

    @Test
    void aPinnedSleepingPortableThePreviousCatalogueKnewIsNotDuplicated() {
        SonosSettings pinned = TestSettings.pinned(Map.of("move", FakeIds.player(2).hashed()), Map.of());
        Catalogue before = CatalogueBuilder.build(inputs(rooms("Kitchen", "Move"), List.of(), Map.of(), FOUND,
            Catalogue.EMPTY), pinned);
        Topology visible = rooms("Kitchen");
        Topology asleep = new Topology(visible.players(), List.of(), List.of(), List.of(
            new VanishedDevice(FakeIds.player(2), VanishedDevice.SLEEPING_REASON)), 2);

        Catalogue after = CatalogueBuilder.build(inputs(asleep, List.of(), Map.of(), FOUND, before), pinned);

        assertThat(after.rooms()).extracting(room -> room.key().value()).containsExactly("kitchen", "move");
        assertThat(after.room(ResourceKey.of("move")).orElseThrow().sleeping()).isTrue();
    }

    @Test
    void aVanishedRoomThatIsNotSleepingIsGone() {
        Catalogue before = build(inputs(rooms("Kitchen", "Move"), List.of(), Map.of(), FOUND, Catalogue.EMPTY));
        Topology visible = rooms("Kitchen");
        Topology gone = new Topology(visible.players(), List.of(), List.of(), List.of(
            new VanishedDevice(FakeIds.player(2), "left")), 2);

        Catalogue after = build(inputs(gone, List.of(), Map.of(), FOUND, before));

        assertThat(after.rooms()).extracting(room -> room.key().value()).containsExactly("kitchen");
    }

    @Test
    void aSleepingRoomThatIsVisibleAgainIsAwakeAndNotDuplicated() {
        Catalogue before = build(inputs(rooms("Kitchen", "Move"), List.of(), Map.of(), FOUND, Catalogue.EMPTY));
        Topology both = new Topology(rooms("Kitchen", "Move").players(), List.of(), List.of(), List.of(
            new VanishedDevice(FakeIds.player(2), VanishedDevice.SLEEPING_REASON)), 3);

        Catalogue after = build(inputs(both, List.of(), Map.of(), FOUND, before));

        assertThat(after.rooms()).hasSize(2);
        assertThat(after.rooms()).noneMatch(Catalogue.RoomEntry::sleeping);
    }

    @Test
    void favouritesGetKeysTypesAndPlayability() {
        List<Favourite> favourites = List.of(
            favourite("FV:1", "Radio 4", "object.item.audioItem.audioBroadcast"),
            favourite("FV:2", "Jazz Mix", "object.container.playlistContainer"),
            new Favourite("FV:3", "Shortcut", FavouriteType.SHORTCUT, null, null, null));

        Catalogue catalogue = build(inputs(rooms("Kitchen"), favourites, Map.of(), FOUND, Catalogue.EMPTY));

        assertThat(catalogue.favourites()).extracting(favourite -> favourite.key().value())
            .containsExactly("jazz_mix", "radio_4", "shortcut");
        assertThat(catalogue.favourites()).extracting(Catalogue.FavouriteEntry::type)
            .containsExactly("playlist", "radio", "other");
        assertThat(catalogue.favourites()).extracting(Catalogue.FavouriteEntry::playable)
            .containsExactly(true, true, false);
        assertThat(catalogue.favourites().get(0).toString()).doesNotContain("x-sonosapi");
        assertThat(catalogue.favourites().get(0).toString()).startsWith("FavouriteEntry[key=").contains("type=")
            .contains("playable=");
    }

    @Test
    void twoFavouritesWithOneTitleCollideUnlessAPinSeparatesThem() {
        List<Favourite> favourites = List.of(favourite("FV:1", "Mix", "object.container"),
            favourite("FV:2", "Mix", "object.container"));

        Catalogue collided = build(inputs(rooms("Kitchen"), favourites, Map.of(), FOUND, Catalogue.EMPTY));
        SonosSettings pinned = TestSettings.pinned(Map.of(), Map.of("mix_two", DeviceIds.of("sonos:fv:", "FV:2")));
        Catalogue separated = CatalogueBuilder.build(inputs(rooms("Kitchen"), favourites, Map.of(), FOUND,
            Catalogue.EMPTY), pinned);

        assertThat(collided.favourites()).isEmpty();
        assertThat(collided.unresolved()).extracting(Catalogue.Unresolved::kind).containsOnly("favourites");
        assertThat(separated.favourites()).extracting(favourite -> favourite.key().value())
            .containsExactly("mix", "mix_two");
    }

    @Test
    void aRoomAndAFavouriteSayWhetherTheirKeyCameFromAPin() {
        List<Favourite> favourites = List.of(favourite("FV:1", "Radio 4", "object.item.audioItem.audioBroadcast"),
            favourite("FV:2", "Jazz Mix", "object.container.playlistContainer"));
        SonosSettings pinned = TestSettings.pinned(Map.of("kitchen_one", FakeIds.player(1).hashed()),
            Map.of("jazz_pick", DeviceIds.of("sonos:fv:", "FV:2")));

        Catalogue catalogue = CatalogueBuilder.build(inputs(rooms("Kitchen", "Study"), favourites, Map.of(), FOUND,
            Catalogue.EMPTY), pinned);

        assertThat(catalogue.rooms()).extracting(room -> room.key().value(), Catalogue.RoomEntry::pinned)
            .containsExactly(tuple("kitchen_one", true), tuple("study", false));
        assertThat(catalogue.favourites()).extracting(favourite -> favourite.key().value(),
            Catalogue.FavouriteEntry::pinned).containsExactly(tuple("jazz_pick", true), tuple("radio_4", false));
        CatalogueBody body = CatalogueBody.of(catalogue, null);
        assertThat(body.rooms()).extracting(CatalogueBody.RoomBody::pinned).containsExactly(true, false);
        assertThat(body.favourites()).extracting(CatalogueBody.FavouriteBody::pinned).containsExactly(true, false);
    }

    @Test
    void aPinThatEqualsTheDerivedKeyIsStillPinned() {
        SonosSettings pinned = TestSettings.pinned(Map.of("kitchen", FakeIds.player(1).hashed()), Map.of());

        Catalogue catalogue = CatalogueBuilder.build(inputs(rooms("Kitchen", "Study"), List.of(), Map.of(), FOUND,
            Catalogue.EMPTY), pinned);

        assertThat(catalogue.rooms()).extracting(room -> room.key().value(), Catalogue.RoomEntry::pinned)
            .containsExactly(tuple("kitchen", true), tuple("study", false));
    }

    @Test
    void aDerivedKeyThatEqualsAPinnedKeyOnAnotherRoomIsNotPinned() {
        SonosSettings pinned = TestSettings.pinned(Map.of("study", FakeIds.player(1).hashed()), Map.of());

        Catalogue catalogue = CatalogueBuilder.build(inputs(rooms("Kitchen", "Study"), List.of(), Map.of(), FOUND,
            Catalogue.EMPTY), pinned);

        assertThat(catalogue.rooms()).extracting(room -> room.key().value(), Catalogue.RoomEntry::id,
            Catalogue.RoomEntry::pinned).containsExactly(tuple("study", FakeIds.player(1).hashed(), true));
        assertThat(catalogue.unresolved()).extracting(Catalogue.Unresolved::reason).containsExactly("collision");
    }

    @Test
    void aPinThatMatchedNothingAddsNoPinnedEntry() {
        SonosSettings pinned = TestSettings.pinned(Map.of("attic", "0123456789abcdef"),
            Map.of("nothing", "fedcba9876543210"));

        Catalogue catalogue = CatalogueBuilder.build(inputs(rooms("Kitchen"), List.of(), Map.of(), FOUND,
            Catalogue.EMPTY), pinned);

        assertThat(catalogue.rooms()).extracting(Catalogue.RoomEntry::pinned).containsExactly(false);
        assertThat(catalogue.favourites()).isEmpty();
        assertThat(catalogue.unresolved()).hasSize(2);
    }

    @Test
    void aSleepingRoomListedBecauseAPinNamesItIsPinnedAndOneCarriedOverFromTheCatalogueBeforeIsNot() {
        Topology visible = rooms("Kitchen");
        Topology asleep = new Topology(visible.players(), List.of(), List.of(), List.of(
            new VanishedDevice(FakeIds.player(2), VanishedDevice.SLEEPING_REASON)), 2);
        SonosSettings pinned = TestSettings.pinned(Map.of("move", FakeIds.player(2).hashed()), Map.of());

        Catalogue fromPin = CatalogueBuilder.build(inputs(asleep, List.of(), Map.of(), FOUND, Catalogue.EMPTY),
            pinned);
        Catalogue carriedAfterPin = CatalogueBuilder.build(inputs(asleep, List.of(), Map.of(), FOUND,
            CatalogueBuilder.build(inputs(rooms("Kitchen", "Move"), List.of(), Map.of(), FOUND, Catalogue.EMPTY),
                pinned)), pinned);
        Catalogue carriedDerived = build(inputs(asleep, List.of(), Map.of(), FOUND,
            build(inputs(rooms("Kitchen", "Move"), List.of(), Map.of(), FOUND, Catalogue.EMPTY))));

        assertThat(fromPin.room(ResourceKey.of("move")).orElseThrow().sleeping()).isTrue();
        assertThat(fromPin.room(ResourceKey.of("move")).orElseThrow().pinned()).isTrue();
        assertThat(carriedAfterPin.room(ResourceKey.of("move")).orElseThrow().pinned()).isTrue();
        assertThat(carriedDerived.room(ResourceKey.of("move")).orElseThrow().sleeping()).isTrue();
        assertThat(carriedDerived.room(ResourceKey.of("move")).orElseThrow().pinned()).isFalse();
    }

    @Test
    void aLongNameIsCutToSixtyFourCharacters() {
        String longName = "x".repeat(100);

        SonosSettings pinned = TestSettings.pinned(Map.of(), Map.of("long", DeviceIds.of("sonos:fv:", "FV:1")));

        Catalogue catalogue = CatalogueBuilder.build(inputs(rooms("Kitchen"), List.of(favourite("FV:1", longName,
            "object.container")), Map.of(), FOUND, Catalogue.EMPTY), pinned);

        assertThat(catalogue.favourites().get(0).name()).hasSize(64);
    }

    @Test
    void configurationThatNamesNoRoomIsListedAsUnresolved() {
        SonosSettings settings = TestSettings.of(3, 60, Map.of("attic", 30), "cellar", Map.of(), Map.of());

        Catalogue catalogue = CatalogueBuilder.build(inputs(rooms("Kitchen"), List.of(), Map.of(), FOUND,
            Catalogue.EMPTY), settings);

        assertThat(catalogue.unresolved()).containsExactlyInAnyOrder(
            new Catalogue.Unresolved("max-volume-per-room", null, "no-room", "attic"),
            new Catalogue.Unresolved("default-coordinator", null, "no-room", null));
    }

    @Test
    void configurationThatNamesARoomIsNotUnresolved() {
        SonosSettings settings = TestSettings.of(3, 60, Map.of("kitchen", 30), "kitchen", Map.of(), Map.of());

        Catalogue catalogue = CatalogueBuilder.build(inputs(rooms("Kitchen"), List.of(), Map.of(), FOUND,
            Catalogue.EMPTY), settings);

        assertThat(catalogue.unresolved()).isEmpty();
    }

    @Test
    void householdsMarkTheChosenOneAndTellItsPlayerCount() {
        String chosen = HouseholdIds.hashed(FakeIds.HOUSEHOLD_1);
        String other = HouseholdIds.hashed(FakeIds.HOUSEHOLD_2);
        HouseholdStatus household = new HouseholdStatus(Discovery.SSDP, HouseholdChoice.CHOSEN,
            List.of(chosen, other), chosen, 3, false, false);

        Catalogue catalogue = build(inputs(rooms("Kitchen"), List.of(), Map.of(), household, Catalogue.EMPTY));

        assertThat(catalogue.households()).containsExactly(new Catalogue.HouseholdEntry(chosen, 3, true),
            new Catalogue.HouseholdEntry(other, null, false));
        assertThat(catalogue.unresolved()).isEmpty();
    }

    @Test
    void anUnmatchedPinOrAnAmbiguousChoiceListsTheHouseholdAsUnresolved() {
        HouseholdStatus unmatched = new HouseholdStatus(Discovery.SSDP, HouseholdChoice.PIN_UNMATCHED, List.of(),
            null, 0, false, false);
        HouseholdStatus ambiguous = new HouseholdStatus(Discovery.SSDP, HouseholdChoice.AMBIGUOUS, List.of(), null,
            0, false, false);

        assertThat(build(inputs(null, List.of(), Map.of(), unmatched, Catalogue.EMPTY)).unresolved())
            .containsExactly(new Catalogue.Unresolved("household", null, "pin-unmatched", null));
        assertThat(build(inputs(null, List.of(), Map.of(), ambiguous, Catalogue.EMPTY)).unresolved())
            .containsExactly(new Catalogue.Unresolved("household", null, "ambiguous", null));
    }

    @Test
    void theUnresolvedListIsSortedSoTheCatalogueIsStable() {
        SonosSettings settings = TestSettings.of(3, 60, Map.of("zed", 30, "attic", 30), "", Map.of(), Map.of());

        Catalogue catalogue = CatalogueBuilder.build(inputs(rooms("Kitchen"), List.of(), Map.of(), FOUND,
            Catalogue.EMPTY), settings);

        assertThat(catalogue.unresolved()).extracting(Catalogue.Unresolved::key).containsExactly("attic", "zed");
    }
}
