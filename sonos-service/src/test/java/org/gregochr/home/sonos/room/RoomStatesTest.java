package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.Map;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.state.GoneState;
import org.gregochr.home.platform.core.state.Unknown;
import org.gregochr.home.sonos.device.Discovery;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.HouseholdChoice;
import org.gregochr.home.sonos.device.HouseholdIds;
import org.gregochr.home.sonos.device.HouseholdStatus;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.Track;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.device.VanishedDevice;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.RecordingReports;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The assembler: what it registers, in which order, and what it reports from what the speakers say. */
class RoomStatesTest {

    private static final ResourceId ROOM_1 = SonosKinds.room(ResourceKey.of("room_1"));
    private static final ResourceId ROOM_2 = SonosKinds.room(ResourceKey.of("room_2"));

    private final FakeSonos sonos = new FakeSonos();
    private final RecordingReports sink = new RecordingReports();
    private RoomStates states;

    @BeforeEach
    void start() {
        states = new RoomStates(sonos, sink, TestSettings.defaults(), StateLock.plain());
        sonos.addListener(states);
        states.start();
    }

    private static RoomState room(Object state) {
        return (RoomState) state;
    }

    @Test
    void startRegistersTheHouseholdAndReportsItAsNotFoundYet() {
        assertThat(sink.registered()).containsExactly(SonosKinds.HOME);
        assertThat(sink.latest().get(SonosKinds.HOME)).isEqualTo(new HomeState(null, false, 0, "ssdp", false, false,
            List.of(), "off",
            Unknown.of(HomeState.class, List.of("apiDisabled", "id", "online", "playersFound", "relay",
                "unresolved"))));
        assertThat(states.catalogue()).isEqualTo(Catalogue.EMPTY);
    }

    @Test
    void aNewRoomIsRegisteredBeforeTheCatalogueNamesIt() {
        sonos.publish(Topologies.of(1, 1));

        List<String> order = sink.order();
        assertThat(order.indexOf("register rooms/room_1")).isPositive()
            .isLessThan(order.indexOf("occurrence household/home"))
            .isLessThan(order.indexOf("report rooms/room_1"));
    }

    @Test
    void aRegisterThatFailsIsRetriedOnTheNextRefreshInsteadOfBeingRememberedAsDone() {
        FakeSonos fake = new FakeSonos();
        AtomicInteger failures = new AtomicInteger(1);
        RecordingReports own = new RecordingReports() {
            @Override
            public synchronized void register(ResourceId resource) {
                if (resource.equals(ROOM_1) && failures.getAndDecrement() > 0) {
                    throw new IllegalStateException("not now");
                }
                super.register(resource);
            }
        };
        RoomStates flakyStates = new RoomStates(fake, own, TestSettings.defaults(), StateLock.plain());
        fake.addListener(flakyStates);
        flakyStates.start();

        assertThatThrownBy(() -> fake.publish(Topologies.of(1, 1))).isInstanceOf(IllegalStateException.class);
        assertThat(own.registered()).doesNotContain(ROOM_1);

        fake.publish(Topologies.of(2, 1));

        assertThat(own.registered()).contains(ROOM_1);
        assertThat(own.latest()).containsKey(ROOM_1);
    }

    @Test
    void theCatalogueChangedOccurrenceIsEmittedOnlyWhenTheCatalogueChanges() {
        sonos.publish(Topologies.of(1, 1));
        sonos.publish(Topologies.of(2, 1));

        assertThat(sink.occurrences()).containsExactly(RoomStates.CATALOGUE_CHANGED);

        sonos.publish(Topologies.of(3, 1, 2));
        assertThat(sink.occurrences()).hasSize(2);
    }

    @Test
    void aRenameIsLoggedAndMakesTheOldKeyGone() {
        sonos.publish(Topologies.of(1, 1));
        Topology renamed = new Topology(List.of(new Player(FakeIds.player(1), "Cooking", Topologies.of(1, 1)
            .players().get(0).address(), 1)), List.of(), List.of(), List.of(), 2);

        try (LogCapture log = new LogCapture()) {
            sonos.publish(renamed);

            assertThat(log.messages()).contains("key changed kind=rooms from=room_1 to=cooking");
        }
        assertThat(sink.latest().get(ROOM_1)).isEqualTo(GoneState.of(FakeIds.player(1).hashed()));
        assertThat(room(sink.latest().get(SonosKinds.room(ResourceKey.of("cooking")))).id())
            .isEqualTo(FakeIds.player(1).hashed());
        assertThat(sink.occurrences()).hasSize(2);
    }

    @Test
    void aVanishedRoomIsGoneAndComesBackWithoutBeingRegisteredTwice() {
        sonos.publish(Topologies.of(1, 1, 2));
        sonos.publish(Topologies.of(2, 1));

        assertThat(sink.latest().get(ROOM_2)).isEqualTo(GoneState.of(FakeIds.player(2).hashed()));

        sonos.publish(Topologies.of(3, 1, 2));

        assertThat(room(sink.latest().get(ROOM_2)).online()).isTrue();
        assertThat(sink.registered()).containsOnlyOnce(ROOM_2);
    }

    @Test
    void aSleepingRoomIsOfflineAndNotGone() {
        sonos.publish(Topologies.of(1, 1, 2));
        Topology visible = Topologies.of(2, 1);

        sonos.publish(new Topology(visible.players(), visible.groups(), List.of(), List.of(
            new VanishedDevice(FakeIds.player(2), VanishedDevice.SLEEPING_REASON)), 2));

        assertThat(sink.latest().get(ROOM_2)).isEqualTo(RoomState.asleep(FakeIds.player(2).hashed()));
        assertThat(states.catalogue().room(ResourceKey.of("room_2")).orElseThrow().sleeping()).isTrue();
    }

    @Test
    void aTopologyOlderThanTheLastIsIgnoredAndAnEqualOneIsTaken() {
        sonos.publish(Topologies.of(5, 1, 2));

        sonos.publish(Topologies.of(4, 1));

        assertThat(states.catalogue().rooms()).hasSize(2);

        sonos.publish(Topologies.of(5, 1));

        assertThat(states.catalogue().rooms()).hasSize(1);
    }

    @Test
    void aRoomsFieldsComeFromItsOwnReportsAndItsCoordinatorsTransport() {
        sonos.publish(Topologies.grouped(1, 1, 2));
        sonos.report(1, new PlayerReport(TransportState.PLAYING, "x-sonosapi-stream:1", SourceKind.RADIO, null, null,
            null, new TrackState.Present(new Track("Title", "Artist", "Album")), 25, false, false));
        sonos.report(2, new PlayerReport(null, null, SourceKind.MEMBER, null, null, null, TrackState.ABSENT, 40,
            true, true));

        RoomState coordinator = room(sink.latest().get(ROOM_1));
        RoomState member = room(sink.latest().get(ROOM_2));

        assertThat(coordinator).isEqualTo(new RoomState(FakeIds.player(1).hashed(), true, false, "room_1",
            List.of("room_1", "room_2"), "PLAYING", 25, false, false, new Track("Title", "Artist", "Album"), "radio",
            null, null, null, null, Unknown.of(RoomState.class, List.of("art", "favourite", "streamTitle")),
            MediaUris.key("x-sonosapi-stream:1")));
        assertThat(member.coordinator()).isEqualTo("room_1");
        assertThat(member.members()).containsExactly("room_1", "room_2");
        assertThat(member.playback()).isEqualTo("PLAYING");
        assertThat(member.volume()).isEqualTo(40);
        assertThat(member.muted()).isTrue();
        assertThat(member.fixedVolume()).isTrue();
        assertThat(member.track()).isEqualTo(new Track("Title", "Artist", "Album"));
        assertThat(member.source()).isEqualTo("radio");
    }

    @ParameterizedTest
    @CsvSource({"QUEUE,queue", "RADIO,radio", "TV,tv", "LINEIN,linein", "AIRPLAY,airplay", "CONNECT,connect",
        "MEMBER,other", "STREAM,stream", "NONE,none", "OTHER,other"})
    void theSourceIsReportedInLowerCaseAndAMemberIsOther(SourceKind kind, String shown) {
        sonos.publish(Topologies.of(1, 1));

        sonos.report(1, new PlayerReport(null, null, kind, null, null, null, TrackState.ABSENT, null, null, null));

        assertThat(room(sink.latest().get(ROOM_1)).source()).isEqualTo(shown);
    }

    @Test
    void aRoomThatHasNotReportedAnythingHasNoFieldsYet() {
        sonos.publish(Topologies.of(1, 1));

        RoomState state = room(sink.latest().get(ROOM_1));

        assertThat(state.playback()).isNull();
        assertThat(state.volume()).isNull();
        assertThat(state.track()).isNull();
        assertThat(state.source()).isNull();
        assertThat(state.favourite()).isNull();
        assertThat(state.streamTitle()).isNull();
    }

    @Test
    void aFavouriteIsNamedByKeyWithoutItsUriWhenTheTransportUriMatches() {
        sonos.publish(Topologies.of(1, 1));
        states.favouritesLoaded(List.of(new Favourite("FV:1", "Jazz Mix", FavouriteType.INSTANT_PLAY,
            "x-sonosapi-stream:9", "<DIDL/>", "object.item.audioItem.audioBroadcast")));

        sonos.report(1, new PlayerReport(null, "x-sonosapi-stream:9", null, null, null, null, TrackState.ABSENT,
            null, null, null));

        RoomState state = room(sink.latest().get(ROOM_1));
        assertThat(state.favourite()).isEqualTo("jazz_mix");
        assertThat(state.toString()).doesNotContain("x-sonosapi");
        assertThat(sink.occurrences()).hasSize(2);
    }

    @Test
    void aNewFavouritesListChangesTheCatalogueAndANewModelDoesToo() {
        sonos.publish(Topologies.of(1, 1));
        int before = sink.occurrences().size();

        states.favouritesLoaded(List.of());
        assertThat(sink.occurrences()).hasSize(before);

        states.modelRead(FakeIds.player(1), "One");

        assertThat(sink.occurrences()).hasSize(before + 1);
        assertThat(states.catalogue().rooms().get(0).model()).isEqualTo("One");
    }

    @Test
    void theHouseholdsFieldsAreReportedAsTheyAre() {
        String chosen = HouseholdIds.hashed(FakeIds.HOUSEHOLD_1);
        sonos.household(new HouseholdStatus(Discovery.SEED, HouseholdChoice.CHOSEN, List.of(chosen), chosen, 2, true,
            false));
        sonos.statusOf(2, false, true);
        states.favouritesLoaded(List.of());

        sonos.publish(Topologies.of(1, 1, 2));

        assertThat(sink.latest().get(SonosKinds.HOME)).isEqualTo(new HomeState(chosen, true, 2, "seed", true, true,
            List.of(), "off", Unknown.of(HomeState.class, List.of("relay"))));
    }

    @Test
    void theHouseholdIsOfflineWhenNoPlayerIsOnline() {
        sonos.statusOf(1, false, false);

        sonos.publish(Topologies.of(1, 1));

        assertThat(((HomeState) sink.latest().get(SonosKinds.HOME)).online()).isFalse();
    }

    @Test
    void whatCannotBeResolvedIsWarnedAboutOnceEach() {
        RoomStates strict = new RoomStates(sonos, new RecordingReports(),
            TestSettings.of(3, 60, Map.of("attic", 20), "", Map.of(), Map.of()), StateLock.plain());
        sonos.addListener(strict);

        try (LogCapture log = new LogCapture()) {
            sonos.publish(Topologies.of(1, 1));
            sonos.publish(Topologies.of(2, 1));
            sonos.publish(Topologies.of(3, 1));

            assertThat(log.messages().stream().filter(message -> message.contains("No usable key")).count())
                .isEqualTo(1);
        }
    }

    @Test
    void anUnresolvedEntryAppearsInTheHouseholdState() {
        RoomStates strict = new RoomStates(sonos, sink, TestSettings.of(3, 60, Map.of("attic", 20), "", Map.of(),
            Map.of()), StateLock.plain());
        sonos.addListener(strict);
        strict.favouritesLoaded(List.of());

        sonos.publish(Topologies.of(1, 1));

        assertThat(((HomeState) sink.latest().get(SonosKinds.HOME)).unresolved())
            .containsExactly("max-volume-per-room/attic");
    }

    @Test
    void aStatusChangeRepublishesTheRoom() {
        sonos.publish(Topologies.of(1, 1));
        sonos.statusOf(1, false, true);

        sonos.statusChanged(1);

        RoomState state = room(sink.latest().get(ROOM_1));
        assertThat(state.online()).isFalse();
        assertThat(state.apiDisabled()).isTrue();
    }

    @Test
    void aHouseholdChangeBuildsTheCatalogueAgain() {
        String chosen = HouseholdIds.hashed(FakeIds.HOUSEHOLD_1);
        sonos.publish(Topologies.of(1, 1));
        sonos.household(new HouseholdStatus(Discovery.SSDP, HouseholdChoice.CHOSEN, List.of(chosen), chosen, 1,
            false, false));

        sonos.householdChanged();

        assertThat(states.catalogue().households()).containsExactly(new Catalogue.HouseholdEntry(chosen, 1, true));
    }

    @Test
    void favouritesChangedIsNotTheAssemblersBusiness() {
        sonos.publish(Topologies.of(1, 1));
        int reports = sink.reports().size();

        sonos.favouritesChanged();

        assertThat(sink.reports()).hasSize(reports);
    }

    @Test
    void fixedVolumeIsKnownOnlyOnceReported() {
        sonos.publish(Topologies.of(1, 1));
        assertThat(states.fixedVolume(FakeIds.player(1))).isFalse();

        sonos.report(1, Bodies.fixed(true));
        assertThat(states.fixedVolume(FakeIds.player(1))).isTrue();

        sonos.report(1, Bodies.fixed(false));
        assertThat(states.fixedVolume(FakeIds.player(1))).isFalse();
    }

    @Test
    void theCatalogueBodyComesFromMemoryWithoutAnyDeviceCall() {
        sonos.publish(Topologies.of(1, 1));
        sonos.clearCalls();

        CatalogueBody body = states.catalogueBody();

        assertThat(body.rooms()).extracting(CatalogueBody.RoomBody::key).containsExactly("room_1");
        assertThat(sonos.calls()).isEmpty();
    }

    @Test
    void theCatalogueBodyNamesCoordinatorsFromTheTopologyItsCatalogueWasBuiltFrom() {
        sonos.publish(Topologies.grouped(1, 1, 2));
        // The link's cache moves on (room_2 now coordinates) before the assembler has been told.
        sonos.setTopology(Topologies.groups(2, new int[] {2, 1}));

        CatalogueBody body = states.catalogueBody();

        assertThat(body.rooms()).extracting(CatalogueBody.RoomBody::key, CatalogueBody.RoomBody::coordinator)
            .containsExactly(tuple("room_1", "room_1"), tuple("room_2", "room_1"));
    }

    @Test
    void theSameReportTwiceCausesOneStateEventAndAChangeCausesAnother() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            PlayerReport report = new PlayerReport(TransportState.PLAYING, "uri", SourceKind.RADIO, null, null, null,
                new TrackState.Present(new Track("T", "A", "B")), 20, false, false);
            rig.sonos.report(1, report);
            long first = rig.store.seq();

            rig.sonos.report(1, report);
            assertThat(rig.store.seq()).isEqualTo(first);

            rig.sonos.report(1, Bodies.volume(21));
            assertThat(rig.store.seq()).isGreaterThan(first);
        }
    }
}
