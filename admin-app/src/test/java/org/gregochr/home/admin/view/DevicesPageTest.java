package org.gregochr.home.admin.view;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.gregochr.home.admin.read.DevicesReads;
import org.gregochr.home.admin.read.Health;
import org.gregochr.home.admin.read.MusicHealth;
import org.gregochr.home.admin.read.Read;
import org.gregochr.home.admin.testing.Bodies;
import org.gregochr.home.admin.testing.Reads;
import org.junit.jupiter.api.Test;

class DevicesPageTest {

    private static final String EMPTY_CATALOGUE = "{}";

    private static DevicesPage page(DevicesReads reads) {
        return DevicesPage.of(reads, 15);
    }

    private static RoomCard room(DevicesPage page, String name) {
        return page.rooms().stream().filter(card -> card.roomName().equals(name)).findFirst().orElseThrow();
    }

    private static HueCard group(DevicesPage page, String name) {
        return page.groups().stream().filter(card -> card.hueName().equals(name)).findFirst().orElseThrow();
    }

    private static DevicesReads sonosRooms(String rooms) {
        return Reads.of("{\"resources\":{" + rooms + "}}", EMPTY_CATALOGUE, "{\"resources\":{}}", EMPTY_CATALOGUE);
    }

    private static DevicesReads hueGroups(String groups) {
        return Reads.of("{\"resources\":{}}", EMPTY_CATALOGUE, "{\"resources\":{" + groups + "}}", EMPTY_CATALOGUE);
    }

    private static String roomOf(String reported) {
        return "\"rooms/lounge\":{\"reported\":" + reported + "}";
    }

    @Test
    void aRoomWithArtLinksItsImageThroughTheRelayAndOneWithoutShowsNone() {
        DevicesReads reads = sonosRooms(roomOf("{\"art\":\"0f1e2d3c4b5a6978\"}") + ",\"rooms/bed1\":{\"reported\":{}}");

        DevicesPage page = page(reads);

        assertThat(room(page, "lounge").roomHasArt()).isTrue();
        assertThat(room(page, "lounge").roomArt()).isEqualTo("art/sonos/rooms/lounge?v=0f1e2d3c4b5a6978");
        assertThat(room(page, "bed1").roomHasArt()).isFalse();
        assertThat(room(page, "bed1").roomArt()).isEmpty();
    }

    @Test
    void theStatsRowCountsEachThingOnce() {
        DevicesPage page = page(Reads.allWell());

        assertThat(page.stats()).containsExactly(new Stat("Rooms playing", "2"), new Stat("Light groups on", "1 of 2"),
            new Stat("Commands in flight", "2"), new Stat("Offline", "1"));
    }

    @Test
    void aTransitioningRoomIsPlayingAndAPausedOneIsNot() {
        DevicesReads reads = sonosRooms(roomOf("{\"playback\":\"TRANSITIONING\"}") + ",\"rooms/bed1\":{\"reported\":"
            + "{\"playback\":\"PAUSED\"}},\"rooms/study\":{\"reported\":{\"playback\":\"PLAYING\",\"gone\":true}}");

        DevicesPage page = page(reads);

        assertThat(page.stats().getFirst()).isEqualTo(new Stat("Rooms playing", "1"));
        assertThat(room(page, "lounge").roomPlaying()).isTrue();
        assertThat(room(page, "bed1").roomPlaying()).isFalse();
        assertThat(room(page, "study").roomPlaying()).as("a gone room is never playing").isFalse();
    }

    @Test
    void theRoomsAreSortedByNameIgnoringCaseThenKey() {
        DevicesPage page = page(Reads.allWell());

        assertThat(page.rooms()).extracting(RoomCard::roomName).containsExactly("Bedroom", "guest_room", "Lounge",
            "study");
        assertThat(page.groups()).extracting(HueCard::hueName).containsExactly("Bed zone", "guest_room", "Lounge");
    }

    @Test
    void theRoomsAreSortedByNameEvenWhenTheKeysSortTheOtherWay() {
        DevicesReads reads = sonosRooms("\"rooms/a\":{\"reported\":{}},\"rooms/b\":{\"reported\":{}}");
        String names = "{\"rooms\":[{\"key\":\"a\",\"name\":\"Zed\"},{\"key\":\"b\",\"name\":\"Alpha\"}]}";
        DevicesReads named = new DevicesReads(reads.sonosState(), Reads.catalogue(names, true), reads.hueState(),
            reads.hueCatalogue(), true, reads.deck(), MusicHealth.NONE);

        assertThat(page(named).rooms()).extracting(RoomCard::roomName).containsExactly("Alpha", "Zed");
    }

    @Test
    void twoRoomsWithTheSameNameAreOrderedByPath() {
        DevicesReads reads = sonosRooms("\"rooms/b\":{\"reported\":{}},\"rooms/a\":{\"reported\":{}}");
        DevicesReads same = new DevicesReads(reads.sonosState(),
            Reads.catalogue("{\"rooms\":[{\"key\":\"a\",\"name\":\"Same\"},{\"key\":\"b\",\"name\":\"Same\"}]}", true),
            reads.hueState(), reads.hueCatalogue(), true, reads.deck(), MusicHealth.NONE);

        assertThat(page(same).rooms()).extracting(RoomCard::roomPath).containsExactly("/v1/rooms/a", "/v1/rooms/b");
    }

    @Test
    void aPlayingLeaderShowsEverythingTheCardHas() {
        RoomCard lounge = room(page(Reads.allWell()), "Lounge");

        assertThat(lounge).isEqualTo(new RoomCard("Lounge", "L", "/v1/rooms/lounge", "Online", "good", true, true,
            "Example Artist – Example Song", true, "radio", true, "Radio One", true, 18, "18 % → 22 %", true,
            "leads Bedroom", true, "pending", true, "art/sonos/rooms/lounge?v=0f1e2d3c4b5a6978"));
    }

    @Test
    void aMutedMemberIsInItsLeadersGroupWithNoActivity() {
        RoomCard bed1 = room(page(Reads.allWell()), "Bedroom");

        assertThat(bed1.roomGroup()).isEqualTo("in Lounge's group");
        assertThat(bed1.roomVolumeText()).isEqualTo("10 %, muted");
        assertThat(bed1.roomHasActivity()).isFalse();
        assertThat(bed1.roomActivity()).isEmpty();
    }

    @Test
    void aSleepingRoomIsAsleepWithNoGroupAndNoVolume() {
        RoomCard sleeper = room(page(Reads.allWell()), "guest_room");

        assertThat(sleeper.roomPillText()).isEqualTo("Asleep");
        assertThat(sleeper.roomPillTone()).isEqualTo("off");
        assertThat(sleeper.roomHasGroup()).isFalse();
        assertThat(sleeper.roomHasVolume()).isFalse();
        assertThat(sleeper.roomVolumeText()).isEmpty();
        assertThat(sleeper.roomHasTrack()).isFalse();
        assertThat(sleeper.roomPlaying()).isFalse();
    }

    @Test
    void aGoneRoomIsGone() {
        RoomCard study = room(page(Reads.allWell()), "study");

        assertThat(study.roomPillText()).isEqualTo("Gone");
        assertThat(study.roomPillTone()).isEqualTo("bad");
    }

    @Test
    void everyPillHasItsWordAndTone() {
        assertThat(pillOf("{\"online\":true}")).containsExactly("Online", "good");
        assertThat(pillOf("{\"online\":false,\"members\":[\"lounge\"]}")).containsExactly("Offline", "bad");
        assertThat(pillOf("{\"online\":false,\"apiDisabled\":null,\"members\":[]}")).as("not known to be asleep")
            .containsExactly("Offline", "bad");
        assertThat(pillOf("{\"online\":false,\"apiDisabled\":false,\"members\":[]}")).containsExactly("Asleep", "off");
        assertThat(pillOf("{\"online\":false,\"apiDisabled\":false,\"members\":[\"lounge\"]}"))
            .as("still has members, so not asleep").containsExactly("Offline", "bad");
        assertThat(pillOf("{\"online\":false,\"apiDisabled\":false}")).as("members not known")
            .containsExactly("Offline", "bad");
        assertThat(pillOf("{\"online\":false,\"apiDisabled\":true,\"members\":[]}"))
            .containsExactly("API disabled", "warn");
        assertThat(pillOf("{\"online\":true,\"apiDisabled\":true}")).containsExactly("API disabled", "warn");
        assertThat(pillOf("{\"gone\":true,\"online\":true,\"apiDisabled\":true}")).containsExactly("Gone", "bad");
        assertThat(pillOf("{}")).containsExactly("Unknown", "warn");
    }

    private static List<String> pillOf(String reported) {
        RoomCard card = page(sonosRooms(roomOf(reported))).rooms().getFirst();
        return List.of(card.roomPillText(), card.roomPillTone());
    }

    @Test
    void anArrowShowsOnlyWhenTheDesiredVolumeDiffers() {
        assertThat(volumeTextOf("{\"volume\":18}", "{\"volume\":{\"volume\":22}}")).isEqualTo("18 % → 22 %");
        assertThat(volumeTextOf("{\"volume\":18}", "{\"volume\":{\"volume\":18}}")).isEqualTo("18 %");
        assertThat(volumeTextOf("{\"volume\":18}", "null")).isEqualTo("18 %");
        assertThat(volumeTextOf("{\"volume\":18,\"fixedVolume\":true}", "null")).isEqualTo("18 %, fixed");
        assertThat(volumeTextOf("{\"volume\":18,\"fixedVolume\":true,\"muted\":true}", "null"))
            .isEqualTo("18 %, fixed, muted");
        assertThat(volumeTextOf("{\"volume\":18,\"fixedVolume\":false,\"muted\":false}", "null")).isEqualTo("18 %");
        assertThat(volumeTextOf("{\"volume\":null}", "{\"volume\":{\"volume\":22}}")).isEmpty();
    }

    private static String volumeTextOf(String reported, String desired) {
        String room = "\"rooms/lounge\":{\"reported\":" + reported + ",\"desired\":" + desired + "}";
        return page(sonosRooms(room)).rooms().getFirst().roomVolumeText();
    }

    @Test
    void theMeterIsClampedToTheScale() {
        assertThat(page(sonosRooms(roomOf("{\"volume\":250}"))).rooms().getFirst().roomVolume()).isEqualTo(100);
        assertThat(page(sonosRooms(roomOf("{\"volume\":-5}"))).rooms().getFirst().roomVolume()).isZero();
        assertThat(page(sonosRooms(roomOf("{\"volume\":0}"))).rooms().getFirst().roomHasVolume()).isTrue();
    }

    @Test
    void pendingBeatsSettlingAndSettlingNeedsOnlyADesired() {
        String pending = "\"pendingCommandId\":\"00000000-0000-4000-8000-000000000001\"";
        String settling = "\"rooms/lounge\":{\"reported\":{},\"desired\":{\"volume\":{\"volume\":3}}}";
        String both = "\"rooms/lounge\":{\"reported\":{},\"desired\":{\"volume\":{\"volume\":3}}," + pending + "}";
        String neither = "\"rooms/lounge\":{\"reported\":{},\"desired\":null}";

        assertThat(page(sonosRooms(settling)).rooms().getFirst().roomActivity()).isEqualTo("settling");
        assertThat(page(sonosRooms(both)).rooms().getFirst().roomActivity()).isEqualTo("pending");
        assertThat(page(sonosRooms(neither)).rooms().getFirst().roomHasActivity()).isFalse();
    }

    @Test
    void theGroupTextHasThreeForms() {
        assertThat(groupOf("{\"coordinator\":\"lounge\",\"members\":[\"lounge\"]}")).isEqualTo("on its own");
        assertThat(groupOf("{\"coordinator\":\"lounge\",\"members\":[\"bed1\",\"lounge\",\"study\"]}"))
            .isEqualTo("leads bed1, study");
        assertThat(groupOf("{\"coordinator\":\"bed1\",\"members\":[\"bed1\",\"lounge\"]}"))
            .isEqualTo("in bed1's group");
        assertThat(groupOf("{\"coordinator\":null,\"members\":[\"lounge\"]}")).isEqualTo("on its own");
        assertThat(groupOf("{\"members\":[]}")).isEmpty();
    }

    @Test
    void aRoomWithSeveralMembersAndNoKnownCoordinatorIsNeverSaidToBeOnItsOwn() {
        assertThat(groupOf("{\"coordinator\":null,\"members\":[\"lounge\",\"bed1\"]}")).isEmpty();
        assertThat(groupOf("{\"members\":[\"lounge\",\"bed1\"]}")).isEmpty();
    }

    private static String groupOf(String reported) {
        return page(sonosRooms(roomOf(reported))).rooms().getFirst().roomGroup();
    }

    @Test
    void theTrackLineFallsBackToTheStreamTitleAndToTheTitleAlone() {
        assertThat(trackOf("{\"track\":{\"title\":\"Song\",\"artist\":null},\"streamTitle\":\"Live\"}"))
            .isEqualTo("Song");
        assertThat(trackOf("{\"track\":{\"title\":null,\"artist\":\"Artist\"},\"streamTitle\":\"Live\"}"))
            .isEqualTo("Live");
        assertThat(trackOf("{\"streamTitle\":\"Live\"}")).isEqualTo("Live");
        assertThat(trackOf("{}")).isEmpty();
    }

    private static String trackOf(String reported) {
        return page(sonosRooms(roomOf(reported))).rooms().getFirst().roomTrack();
    }

    @Test
    void aSourceAndAFavouriteShowOnlyWhenKnown() {
        RoomCard none = page(sonosRooms(roomOf("{}"))).rooms().getFirst();
        RoomCard some = page(sonosRooms(roomOf("{\"source\":\"tv\",\"favourite\":\"radio_one\"}"))).rooms().getFirst();

        assertThat(none.roomHasSource()).isFalse();
        assertThat(none.roomHasFavourite()).isFalse();
        assertThat(none.roomFavourite()).isEmpty();
        assertThat(some.roomHasSource()).isTrue();
        assertThat(some.roomSource()).isEqualTo("tv");
        assertThat(some.roomFavourite()).as("a favourite the catalogue does not name shows by its key")
            .isEqualTo("radio_one");
    }

    @Test
    void aHueGroupShowsEverythingTheCardHas() {
        HueCard lounge = group(page(Reads.allWell()), "Lounge");

        assertThat(lounge).isEqualTo(new HueCard("Lounge", "L", "room", "/v1/rooms/lounge", "Online", "good", "On",
            true, 60, "60 % → 35 %", true, "Relax", true, "pending"));
    }

    @Test
    void aZoneIsAZoneAndAnOffGroupIsOff() {
        HueCard zone = group(page(Reads.allWell()), "Bed zone");

        assertThat(zone.hueKind()).isEqualTo("zone");
        assertThat(zone.huePath()).isEqualTo("/v1/zones/bed_zone");
        assertThat(zone.hueOnText()).isEqualTo("Off");
        assertThat(zone.hueBrightnessText()).isEqualTo("0 %");
        assertThat(zone.hueHasScene()).isFalse();
        assertThat(zone.hueScene()).isEmpty();
        assertThat(zone.hueHasActivity()).isFalse();
    }

    @Test
    void aGoneGroupIsGoneAndOffline() {
        HueCard gone = group(page(Reads.allWell()), "guest_room");

        assertThat(gone.huePillText()).isEqualTo("Gone");
        assertThat(gone.huePillTone()).isEqualTo("bad");
        assertThat(gone.hueOnText()).isEqualTo("Unknown");
        assertThat(gone.hueHasBrightness()).isFalse();
        assertThat(gone.hueBrightnessText()).isEmpty();
    }

    @Test
    void everyGroupPillHasItsWordAndTone() {
        assertThat(groupPill("{\"online\":true}")).containsExactly("Online", "good");
        assertThat(groupPill("{\"online\":false}")).containsExactly("Offline", "bad");
        assertThat(groupPill("{\"online\":true,\"gone\":true}")).containsExactly("Gone", "bad");
        assertThat(groupPill("{}")).containsExactly("Unknown", "warn");
    }

    private static List<String> groupPill(String reported) {
        HueCard card = page(hueGroups("\"rooms/lounge\":{\"reported\":" + reported + "}")).groups().getFirst();
        return List.of(card.huePillText(), card.huePillTone());
    }

    @Test
    void theBrightnessArrowShowsOnlyWhenTheDesiredWholePercentDiffers() {
        assertThat(brightnessText(60.0, "{\"lighting\":{\"brightness\":35.0}}")).isEqualTo("60 % → 35 %");
        assertThat(brightnessText(60.0, "{\"lighting\":{\"brightness\":60.0}}")).isEqualTo("60 %");
        assertThat(brightnessText(60.0, "{\"lighting\":{\"brightness\":60.4}}")).isEqualTo("60 %");
        assertThat(brightnessText(60.0, "{\"lighting\":{\"on\":false}}")).isEqualTo("60 %");
        assertThat(brightnessText(60.0, "null")).isEqualTo("60 %");
    }

    private static String brightnessText(double brightness, String desired) {
        String group = "\"rooms/lounge\":{\"reported\":{\"brightness\":" + brightness + "},\"desired\":" + desired
            + "}";
        return page(hueGroups(group)).groups().getFirst().hueBrightnessText();
    }

    @Test
    void aSceneNeedsNoCatalogueAndASettlingGroupHasNoPendingId() {
        HueCard card = page(hueGroups("\"rooms/lounge\":{\"reported\":{\"activeScene\":\"lounge_relax\"},"
            + "\"desired\":{\"lighting\":{\"on\":true}}}")).groups().getFirst();

        assertThat(card.hueScene()).isEqualTo("lounge_relax");
        assertThat(card.hueActivity()).isEqualTo("settling");
    }

    @Test
    void groupsOnCountsOnlyGroupsThatAreNotGone() {
        DevicesReads reads = hueGroups("\"rooms/a\":{\"reported\":{\"on\":true}},\"rooms/b\":{\"reported\":"
            + "{\"on\":true,\"gone\":true}},\"zones/c\":{\"reported\":{\"on\":false}}");

        assertThat(page(reads).stats().get(1)).isEqualTo(new Stat("Light groups on", "1 of 2"));
    }

    @Test
    void theDotsComeFromTheStatusResources() {
        assertThat(page(Reads.allWell()).frame().frameDots()).containsExactly(new Dot("Sonos", "good", "Online"),
            new Dot("Hue", "good", "Online"), new Dot("Deck", "good", "Up"));
    }

    @Test
    void aStatusResourceThatSaysOfflineOrNothingIsOfflineOrUnknown() {
        DevicesReads reads = Reads.of("{\"resources\":{\"household/home\":{\"reported\":{\"online\":false}}}}",
            EMPTY_CATALOGUE, "{\"resources\":{}}", EMPTY_CATALOGUE);

        assertThat(page(reads).frame().frameDots()).startsWith(new Dot("Sonos", "bad", "Offline"),
            new Dot("Hue", "warn", "Unknown"));
    }

    @Test
    void aServiceThatCouldNotBeReadIsUnreachableAndItsSectionsAreEmpty() {
        DevicesReads reads = new DevicesReads(Reads.missing("timeout"), Reads.missing("timeout"),
            Reads.hueState(Bodies.HUE_STATE), Reads.catalogue(Bodies.HUE_CATALOGUE, false), true,
            new Read.Got<>(new Health("UP")), MusicHealth.NONE);

        DevicesPage page = page(reads);

        assertThat(page.frame().frameDots()).startsWith(new Dot("Sonos", "bad", "Unreachable"));
        assertThat(page.rooms()).isEmpty();
        assertThat(page.groups()).hasSize(3);
        assertThat(page.stats()).containsExactly(new Stat("Rooms playing", "-"), new Stat("Light groups on", "1 of 2"),
            new Stat("Commands in flight", "1"), new Stat("Offline", "0"));
        assertThat(page.banners()).extracting(Banner::bannerText).containsExactly(
            "Sonos state could not be read (timeout).", "Sonos names could not be read (timeout).");
    }

    @Test
    void whenNeitherServiceCanBeReadNoCountIsMadeUp() {
        DevicesReads reads = new DevicesReads(Reads.missing("refused"), Reads.missing("refused"),
            Reads.missing("status 503"), Reads.missing("status 503"), false, Reads.missing("not configured"),
            MusicHealth.NONE);

        DevicesPage page = page(reads);

        assertThat(page.stats()).containsExactly(new Stat("Rooms playing", "-"), new Stat("Light groups on", "-"),
            new Stat("Commands in flight", "-"), new Stat("Offline", "-"));
        assertThat(page.banners()).extracting(Banner::bannerText).containsExactly(
            "Sonos state could not be read (refused).", "Sonos names could not be read (refused).",
            "Hue state could not be read (status 503).", "Hue names could not be read (status 503).");
        assertThat(page.frame().frameDots()).containsExactly(new Dot("Sonos", "bad", "Unreachable"),
            new Dot("Hue", "bad", "Unreachable"));
    }

    @Test
    void whenOnlyHueCanBeReadTheCommonCountsAreThatServicesAlone() {
        DevicesReads reads = new DevicesReads(Reads.missing("refused"), Reads.missing("refused"),
            Reads.hueState(Bodies.HUE_STATE), Reads.catalogue(Bodies.HUE_CATALOGUE, false), false,
            Reads.missing("x"), MusicHealth.NONE);

        assertThat(page(reads).stats()).contains(new Stat("Commands in flight", "1"), new Stat("Offline", "0"));
    }

    @Test
    void whenOnlySonosCanBeReadTheCommonCountsAreThatServicesAlone() {
        DevicesReads reads = new DevicesReads(Reads.sonosState(Bodies.SONOS_STATE),
            Reads.catalogue(Bodies.SONOS_CATALOGUE, true), Reads.missing("refused"), Reads.missing("refused"),
            false, Reads.missing("x"), MusicHealth.NONE);

        assertThat(page(reads).stats()).containsExactly(new Stat("Rooms playing", "2"),
            new Stat("Light groups on", "-"),
            new Stat("Commands in flight", "1"), new Stat("Offline", "1"));
    }

    @Test
    void theDeckCardIsHiddenWhenNotConfiguredAndShowsDownOrUnreachable() {
        DevicesReads hidden = new DevicesReads(Reads.sonosState(Bodies.SONOS_STATE), Reads.missing("x"),
            Reads.hueState(Bodies.HUE_STATE), Reads.missing("x"), false, Reads.missing("not configured"),
            MusicHealth.NONE);
        DevicesReads down = withDeck(new Read.Got<>(new Health("DOWN")));
        DevicesReads unreachable = withDeck(Reads.missing("timeout"));

        assertThat(page(hidden).frame().frameDots()).extracting(Dot::dotName).containsExactly("Sonos", "Hue");
        assertThat(page(hidden).banners()).extracting(Banner::bannerText)
            .doesNotContain("Deck health could not be read (not configured).");
        assertThat(page(down).frame().frameDots().getLast()).isEqualTo(new Dot("Deck", "bad", "Down"));
        assertThat(page(down).banners()).isEmpty();
        assertThat(page(unreachable).frame().frameDots().getLast()).isEqualTo(new Dot("Deck", "bad", "Unreachable"));
        assertThat(page(unreachable).banners()).extracting(Banner::bannerText)
            .containsExactly("Deck health could not be read (timeout).");
    }

    private static DevicesReads withDeck(Read<Health> deck) {
        DevicesReads well = Reads.allWell();
        return new DevicesReads(well.sonosState(), well.sonosCatalogue(), well.hueState(), well.hueCatalogue(), true,
            deck, MusicHealth.NONE);
    }

    @Test
    void aMissingCatalogueShowsKeysAndSaysSo() {
        DevicesReads well = Reads.allWell();
        DevicesReads reads = new DevicesReads(well.sonosState(), Reads.missing("status 503"), well.hueState(),
            Reads.missing("status 503"), true, well.deck(), MusicHealth.NONE);

        DevicesPage page = page(reads);

        assertThat(page.rooms()).extracting(RoomCard::roomName).containsExactly("bed1", "guest_room", "lounge",
            "study");
        assertThat(room(page, "lounge").roomGroup()).isEqualTo("leads bed1");
        assertThat(room(page, "lounge").roomFavourite()).isEqualTo("radio_one");
        assertThat(group(page, "lounge").hueScene()).isEqualTo("lounge_relax");
        assertThat(page.banners()).extracting(Banner::bannerText).containsExactly(
            "Sonos names could not be read (status 503).", "Hue names could not be read (status 503).");
    }

    @Test
    void aThingInTheCatalogueButNotInTheStateIsNotShownAndOneInTheStateAloneIsShownByItsKey() {
        DevicesReads reads = Reads.of("{\"resources\":{\"rooms/in_state\":{\"reported\":{}}}}",
            "{\"rooms\":[{\"key\":\"only_catalogue\",\"name\":\"Only Catalogue\"}]}",
            "{\"resources\":{\"zones/z_state\":{\"reported\":{}}}}",
            "{\"zones\":[{\"key\":\"z_cat\",\"name\":\"Z Cat\"}]}");

        DevicesPage page = page(reads);

        assertThat(page.rooms()).extracting(RoomCard::roomName).containsExactly("in_state");
        assertThat(page.groups()).extracting(HueCard::hueName).containsExactly("z_state");
    }

    @Test
    void theFrameCarriesTheRefreshAndTheLinksWithDevicesCurrent() {
        Frame on = DevicesPage.of(Reads.allWell(), 15).frame();
        Frame off = DevicesPage.of(Reads.allWell(), 0).frame();

        assertThat(on.frameRefreshes()).isTrue();
        assertThat(on.frameRefreshSeconds()).isEqualTo(15);
        assertThat(off.frameRefreshes()).isFalse();
        assertThat(off.frameRefreshSeconds()).isZero();
        assertThat(on.frameTitle()).isEqualTo("Devices");
        assertThat(on.frameNav()).containsExactly(new Frame.Nav("Devices", "", true),
            new Frame.Nav("Favourites and scenes", "catalogue", false), new Frame.Nav("Music", "music", false),
            new Frame.Nav("Commands", "commands", false), new Frame.Nav("Discovery", "discovery", false));
    }

    @Test
    void theModelNamesEachPartForTheTemplate() {
        DevicesPage page = page(Reads.allWell());

        assertThat(page.model()).containsOnlyKeys("frame", "banners", "stats", "rooms", "groups")
            .containsEntry("frame", page.frame()).containsEntry("stats", page.stats())
            .containsEntry("rooms", page.rooms()).containsEntry("groups", page.groups())
            .containsEntry("banners", page.banners());
    }

    @Test
    void theTileLetterIsTheFirstLetterInUpperCaseOrAQuestionMark() {
        assertThat(Letters.of("lounge")).isEqualTo("L");
        assertThat(Letters.of("école")).isEqualTo("É");
        assertThat(Letters.of("😀 smile")).as("a whole code point, not half a pair")
            .isEqualTo("😀");
        assertThat(Letters.of("")).isEqualTo("?");
    }

    @Test
    void theMeterTextRoundsHalfUpAndClamps() {
        assertThat(Percent.meter(59.5)).isEqualTo(60);
        assertThat(Percent.meter(59.4)).isEqualTo(59);
        assertThat(Percent.meter(100.4)).isEqualTo(100);
        assertThat(Percent.meter(-0.4)).isZero();
        assertThat(Percent.text(35.5)).isEqualTo("36 %");
    }

    @Test
    void theTonesHaveTheirCssNames() {
        assertThat(Tone.values()).extracting(Tone::css).containsExactly("good", "warn", "bad", "off");
    }
}
