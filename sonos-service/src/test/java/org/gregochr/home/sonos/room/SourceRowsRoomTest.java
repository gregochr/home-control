package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.state.Known;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.PlayerStatus;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.testing.RecordingReports;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The rows of ADR-0045's table as a room and the household show them. */
class SourceRowsRoomTest {

    private static final ResourceId ROOM_1 = SonosKinds.room(ResourceKey.of("room_1"));
    private static final ResourceId ROOM_2 = SonosKinds.room(ResourceKey.of("room_2"));
    private static final String STATION = "x-rincon-mp3radio://radio.invalid/one";
    private static final String[] PLAYED = {"art", "favourite", "item", "playback", "source", "streamTitle", "track"};
    private static final String[] RENDERED = {"fixedVolume", "muted", "volume"};

    private final FakeSonos sonos = new FakeSonos();
    private final RecordingReports sink = new RecordingReports();
    private RoomStates states;

    @BeforeEach
    void start() {
        states = new RoomStates(sonos, sink, TestSettings.defaults(), StateLock.plain());
        sonos.addListener(states);
        states.start();
        states.favouritesLoaded(List.of());
    }

    private RoomState room(ResourceId id) {
        return (RoomState) sink.latest().get(id);
    }

    private List<String> unknown(ResourceId id) {
        return room(id).unknown().names();
    }

    private HomeState home() {
        return (HomeState) sink.latest().get(SonosKinds.HOME);
    }

    private static PlayerReport playing(String uri, SourceKind source) {
        return new PlayerReport(TransportState.PLAYING, uri, source, "", null, null, TrackState.CLEARED, null, null,
            null, null, "");
    }

    private static PlayerReport following(int leader) {
        return playing("x-rincon:" + FakeIds.player(leader).uuid(), SourceKind.MEMBER);
    }

    private static PlayerReport sound() {
        return new PlayerReport(null, null, null, null, null, null, TrackState.ABSENT, 20, false, false);
    }

    private void solo() {
        sonos.publish(Topologies.of(1, 1));
        sonos.report(1, sound());
        sonos.report(1, playing("", SourceKind.NONE));
    }

    private void pair() {
        sonos.publish(Topologies.grouped(1, 1, 2));
        sonos.report(1, sound());
        sonos.report(2, sound());
        sonos.report(1, playing("", SourceKind.NONE));
        sonos.report(2, following(1));
    }

    @Test
    void lostOnTheTransportTakesWhatPlaysAndNotTheVolume() {
        solo();

        sonos.lost(1, EventService.AV_TRANSPORT);

        assertThat(unknown(ROOM_1)).containsExactly(PLAYED);
        assertThat(room(ROOM_1).playback()).isEqualTo("PLAYING");
    }

    @Test
    void lostOnTheRenderingControlTakesTheVolumeAndNothingOfWhatPlays() {
        solo();

        sonos.lost(1, EventService.RENDERING_CONTROL);

        assertThat(unknown(ROOM_1)).containsExactly(RENDERED);
        assertThat(room(ROOM_1).volume()).isEqualTo(20);
    }

    @Test
    void notRestoredByAnOrdinaryReportAndRestoredByAWholeOne() {
        solo();
        sonos.lost(1, EventService.RENDERING_CONTROL);

        sonos.report(1, sound());
        assertThat(unknown(ROOM_1)).containsExactly(RENDERED);

        sonos.heard(1, EventService.RENDERING_CONTROL, sound());
        assertThat(unknown(ROOM_1)).isEmpty();
    }

    @Test
    void lostWhenOfflineAndReadFromReadToReadAfterwards() {
        solo();

        sonos.status(1, new PlayerStatus(false, false));
        sonos.statusChanged(1);
        assertThat(unknown(ROOM_1)).contains("volume", "playback");
        assertThat(room(ROOM_1).volume()).isEqualTo(20);
        sonos.status(1, new PlayerStatus(true, false));
        sonos.statusChanged(1);
        assertThat(unknown(ROOM_1)).contains("volume", "playback");

        sonos.heard(1, EventService.RENDERING_CONTROL, sound());
        sonos.heard(1, EventService.AV_TRANSPORT, playing("", SourceKind.NONE));

        assertThat(unknown(ROOM_1)).isEmpty();
    }

    @Test
    void lostWhenRefusing() {
        solo();

        sonos.status(1, new PlayerStatus(true, true));
        sonos.statusChanged(1);

        assertThat(unknown(ROOM_1)).contains("volume", "playback");
    }

    @Test
    void lostWhenGoneFromTheTopology() {
        sonos.publish(Topologies.of(1, 1, 2));
        sonos.report(2, sound());
        sonos.publish(Topologies.of(2, 1));

        sonos.publish(Topologies.of(3, 1, 2));

        assertThat(unknown(ROOM_2)).contains("volume");
        assertThat(room(ROOM_2).volume()).isEqualTo(20);
    }

    @Test
    void aCoordinatorOfflineTakesWhatItsGroupPlays() {
        pair();
        assertThat(unknown(ROOM_2)).isEmpty();

        sonos.status(1, new PlayerStatus(false, false));
        sonos.statusChanged(1);

        assertThat(unknown(ROOM_2)).containsExactly(PLAYED);
        assertThat(room(ROOM_2).playback()).isEqualTo("PLAYING");
    }

    @Test
    void aCoordinatorThatSaysItFollowsSettlesNothingForItsGroup() {
        sonos.publish(Topologies.grouped(1, 1, 2));
        sonos.report(2, sound());
        sonos.report(2, following(1));
        sonos.report(1, sound());

        sonos.report(1, following(3));

        assertThat(unknown(ROOM_2)).containsExactly(PLAYED);
        assertThat(room(ROOM_2).source()).as("what is shown is the coordinator's").isEqualTo("other");
    }

    @Test
    void aRoomThatLeadsItselfKnowsWhatItPlaysThroughALostGroupingUntilItsOwnTransportFollowsAnother() {
        solo();

        states.topologyLost(5);
        assertThat(unknown(ROOM_1)).containsExactly("coordinator", "members");

        sonos.report(1, following(3));

        assertThat(unknown(ROOM_1)).containsExactly("art", "coordinator", "favourite", "item", "members", "playback",
            "source", "streamTitle", "track");
    }

    @Test
    void lostOnTheTopologyUntilAReadBegunAfterwards() {
        pair();

        states.topologyLost(5);

        assertThat(unknown(ROOM_2)).contains("coordinator", "members", "playback");
        assertThat(home().unknown().names()).contains("playersFound", "unresolved");
        sonos.publish(Topologies.grouped(4, 1, 2));
        assertThat(unknown(ROOM_2)).as("begun before the loss").contains("members");

        sonos.publish(Topologies.grouped(6, 1, 2));

        assertThat(unknown(ROOM_2)).isEmpty();
        assertThat(home().unknown().names()).doesNotContain("playersFound", "unresolved");
    }

    @Test
    void lostOnTheFavouritesUntilTheListIsReadAgain() {
        sonos.publish(Topologies.of(1, 1));
        sonos.report(1, sound());
        sonos.report(1, playing("", SourceKind.NONE));
        sonos.report(1, playing(STATION, SourceKind.RADIO));
        states.playedStream(FakeIds.player(1), "A title", STATION);

        states.favouritesLost();
        assertThat(unknown(ROOM_1)).containsExactly("favourite");
        assertThat(home().unknown().names()).contains("unresolved");

        states.favouritesLoaded(List.of());
        assertThat(unknown(ROOM_1)).isEmpty();
    }

    @Test
    void aFavouriteShownWhileTheListIsNotHeardIsNotStoodBy() {
        states.favouritesLoaded(List.of(new Favourite("FV:2/1", "Invented Radio", FavouriteType.INSTANT_PLAY,
            STATION, "", "", "", null)));
        solo();
        sonos.report(1, playing(STATION, SourceKind.RADIO));
        assertThat(unknown(ROOM_1)).doesNotContain("favourite");

        states.favouritesLost();

        assertThat(room(ROOM_1).favourite()).isEqualTo("invented_radio");
        assertThat(unknown(ROOM_1)).contains("favourite");
    }

    @Test
    void whatAQueueWasFilledFromIsStoodByAgainOnceAReportNamesIt() {
        solo();
        String queue = "x-rincon-queue:" + FakeIds.player(1).uuid() + "#0";
        PlayerReport filled = new PlayerReport(TransportState.PLAYING, queue, SourceKind.QUEUE, "", null, null,
            TrackState.CLEARED, null, null, null, null, STATION);
        sonos.report(1, filled);
        sonos.lost(1, EventService.RENDERING_CONTROL);
        assertThat(unknown(ROOM_1)).as("the volume's subscription says nothing of the queue")
            .containsExactly(RENDERED);
        sonos.lost(1, EventService.AV_TRANSPORT);

        sonos.heard(1, EventService.AV_TRANSPORT, filled);

        assertThat(unknown(ROOM_1)).doesNotContain("item", "favourite");
    }

    @Test
    void aShortAbsenceLeavesNoTitleKnownToBeNone() {
        solo();
        sonos.report(1, playing(STATION, SourceKind.RADIO));
        assertThat(unknown(ROOM_1)).doesNotContain("streamTitle");

        sonos.status(1, new PlayerStatus(false, false));
        sonos.statusChanged(1);
        sonos.status(1, new PlayerStatus(true, false));
        sonos.statusChanged(1);
        sonos.heard(1, EventService.AV_TRANSPORT, playing(STATION, SourceKind.RADIO));

        assertThat(unknown(ROOM_1)).doesNotContain("streamTitle");
    }

    @Test
    void aSearchThatEndsWithNoHouseholdHasFoundNothingAndKnowsIt() {
        states.relayStatus("off");
        sonos.householdChanged();

        assertThat(home().unknown().names()).doesNotContain("online", "playersFound", "discovery");
        assertThat(home().online()).isFalse();
        assertThat(home().playersFound()).isZero();
    }

    @Test
    void aQuietHourOfReadsAndTopologiesChangesNoState() {
        pair();
        Map<ResourceId, Object> before = sink.latest();
        int reported = sink.reports().size();

        for (int read = 0; read < 12; read++) {
            sonos.heard(1, EventService.RENDERING_CONTROL, sound());
            sonos.heard(2, EventService.RENDERING_CONTROL, sound());
            sonos.heard(1, EventService.AV_TRANSPORT, playing("", SourceKind.NONE));
            sonos.publish(Topologies.grouped(2 + read, 1, 2));
        }

        // the platform sends an event only for a state that differs from the one it holds
        assertThat(sink.reports().subList(reported, sink.reports().size()))
            .isNotEmpty()
            .allSatisfy(report -> assertThat(report.state()).isEqualTo(before.get(report.resource())));
    }

    @Test
    void unknownIsNeverAValueAPlayerNeverSent() {
        sonos.publish(Topologies.of(1, 1));
        sonos.status(1, new PlayerStatus(Known.of(true), Known.unknown()));
        sonos.statusChanged(1);

        assertThat(room(ROOM_1).online()).as("shown as main showed it").isTrue();
        assertThat(unknown(ROOM_1)).contains("online", "apiDisabled");
    }

    @Test
    void aReportFromBeforeALossStillShowsItsValuesAndRestoresNothing() {
        solo();
        sonos.lost(1, EventService.AV_TRANSPORT);

        states.oldPlayerReport(FakeIds.player(1), playing(STATION, SourceKind.RADIO));

        assertThat(room(ROOM_1).playback()).isEqualTo("PLAYING");
        assertThat(room(ROOM_1).source()).isEqualTo("radio");
        assertThat(unknown(ROOM_1)).containsExactly(PLAYED);
    }

    @Test
    void aReportFromBeforeALossDoesNotSayWhereAQueueWasFilledFrom() {
        solo();
        sonos.lost(1, EventService.AV_TRANSPORT);
        String queue = "x-rincon-queue:" + FakeIds.player(1).uuid() + "#0";

        states.oldPlayerReport(FakeIds.player(1), new PlayerReport(null, queue, SourceKind.QUEUE, null, null, null,
            TrackState.ABSENT, null, null, null, null, STATION));
        sonos.heard(1, EventService.AV_TRANSPORT, new PlayerReport(TransportState.PLAYING, queue, SourceKind.QUEUE,
            null, null, null, TrackState.CLEARED, null, null, null, null, null));

        assertThat(unknown(ROOM_1)).contains("item", "streamTitle");
    }

    private static String[] everythingOfItsOwnAndItsGroups() {
        return Stream.concat(Stream.of(PLAYED), Stream.of(RENDERED)).sorted().toArray(String[]::new);
    }

    @ParameterizedTest
    @CsvSource({"false, false", "true, true"})
    void aMemberThatCannotBeUsedStandsByNothingItsGroupPlaysBeforeAnyLossIsTold(boolean online, boolean refuses) {
        pair();

        sonos.statusOf(2, online, refuses);
        sonos.statusChanged(2);

        assertThat(room(ROOM_2).online()).isFalse();
        assertThat(unknown(ROOM_2)).containsExactly(everythingOfItsOwnAndItsGroups());
        assertThat(unknown(ROOM_1)).as("its coordinator is heard as before").isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"false, false", "true, true"})
    void aCoordinatorThatCannotBeUsedSpeaksForNobodyInTheSameReport(boolean online, boolean refuses) {
        pair();
        int before = sink.reports().size();

        sonos.statusOf(1, online, refuses);
        sonos.statusChanged(1);

        assertThat(unknown(ROOM_1)).containsExactly(everythingOfItsOwnAndItsGroups());
        assertThat(unknown(ROOM_2)).containsExactly(PLAYED);
        assertThat(sink.reports().subList(before, sink.reports().size())).extracting(report -> report.resource())
            .contains(ROOM_2);
    }

    @ParameterizedTest
    @CsvSource({"1", "2"})
    void aReportAnotherPublisherMakesBeforeThePlayersLossIsToldStandsByNothing(int gone) {
        pair();

        sonos.statusOf(gone, false, false);
        // the favourites are read on a thread of their own, which reports health as it is
        states.favouritesLoaded(List.of(
            new Favourite("FV:1", "Morning", FavouriteType.INSTANT_PLAY, STATION, "", null)));

        ResourceId room = gone == 1 ? ROOM_1 : ROOM_2;
        assertThat(room(room).online()).isFalse();
        assertThat(unknown(room)).containsExactly(everythingOfItsOwnAndItsGroups());
        if (gone == 1) {
            assertThat(unknown(ROOM_2)).containsExactly(PLAYED);
        }
    }

    @Test
    void aMemberWhoseOwnTransportIsLostIsKnownThroughItsCoordinatorWhenItsLastWordAgreed() {
        pair();

        sonos.lost(2, EventService.AV_TRANSPORT);

        assertThat(unknown(ROOM_2)).isEmpty();
    }

    @Test
    void oneThatNeverSaidItsOwnTransportIsKnownThroughItsCoordinatorToo() {
        sonos.publish(Topologies.grouped(1, 1, 2));
        sonos.report(1, sound());
        sonos.report(2, sound());
        sonos.report(1, playing("", SourceKind.NONE));

        sonos.lost(2, EventService.AV_TRANSPORT);

        assertThat(unknown(ROOM_2)).isEmpty();
    }

    @Test
    void oneWhoseLastWordContradictedTheGroupingDoesNotKnowWhatItPlaysUntilItIsHeardAgain() {
        pair();
        sonos.report(2, playing("", SourceKind.NONE));
        assertThat(unknown(ROOM_2)).containsExactly(PLAYED);

        sonos.lost(2, EventService.AV_TRANSPORT);
        assertThat(unknown(ROOM_2)).containsExactly(PLAYED);

        sonos.heard(2, EventService.AV_TRANSPORT, following(1));
        assertThat(unknown(ROOM_2)).isEmpty();
    }

    @Test
    void whereWhetherAPlayerCanBeUsedIsUnknownItsSourcesAloneSayWhatIsKnown() {
        pair();

        sonos.status(2, PlayerStatus.UNCONTACTED);

        assertThat(unknown(ROOM_2)).containsExactly("apiDisabled", "online");
    }
}
