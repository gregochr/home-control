package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.GlobalPlayer;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

/** One record for each player of the station it was loaded with by number (docs/STEP-12B.md section 3). */
class LoadRecordsTest {

    private static final PlayerId ONE = FakeIds.player(1);
    private static final PlayerId TWO = FakeIds.player(2);
    private static final Favourite STATION = GlobalPlayer.station("global_svc_901", "Mine", null);
    private static final String ADDRESS = STATION.uri();
    private static final String QUEUE = "x-rincon-queue:queue#0";

    private final LoadRecords loads = new LoadRecords();

    private String titleOn(PlayerId player) {
        return loads.titled(player, GlobalPlayer.station("global_svc_901", "", null)).title();
    }

    private void load(PlayerId player) {
        loads.writing(player, STATION, ADDRESS).loaded();
    }

    @Test
    void otherMediaEndsALoadOnlyOnceTheSpeakerHasSaidItHoldsIt() {
        load(ONE);
        loads.reported(ONE, QUEUE);
        loads.reported(ONE, null);
        assertThat(loads.byNumber(ONE, ADDRESS)).isTrue();

        loads.reported(ONE, ADDRESS);
        loads.reported(ONE, "x-rincon:" + TWO.uuid());
        assertThat(titleOn(ONE)).isEqualTo("Mine");
        loads.reported(ONE, QUEUE);

        assertThat(loads.byNumber(ONE, ADDRESS)).isFalse();
        assertThat(titleOn(ONE)).isEqualTo("global_svc_901");
    }

    @Test
    void anAddressThePlayerAlreadyReportsIsSeenWhenTheLoadIsOut() {
        loads.reported(ONE, ADDRESS);
        load(ONE);

        loads.reported(ONE, QUEUE);

        assertThat(loads.byNumber(ONE, ADDRESS)).isFalse();
    }

    @Test
    void anotherAddressOfTheSameLoadHasToBeSeenForItself() {
        String relayed = "x-rincon-mp3radio://127.0.0.1:1/radio/global_svc_901";
        LoadRecords.Writing writing = loads.writing(ONE, STATION, relayed);
        writing.addressed(ADDRESS);
        writing.loaded();
        loads.reported(ONE, QUEUE);
        assertThat(loads.byNumber(ONE, ADDRESS)).isTrue();

        loads.reported(ONE, ADDRESS);
        loads.reported(ONE, QUEUE);

        assertThat(loads.byNumber(ONE, ADDRESS)).isFalse();
    }

    @Test
    void aLoadThatLoadedNothingGivesBackWhatWasThere() {
        load(ONE);
        loads.reported(ONE, ADDRESS);

        LoadRecords.Writing writing = loads.writing(ONE, null, null);
        assertThat(loads.byNumber(ONE, ADDRESS)).isFalse();
        assertThat(writing.nothingLoaded()).isTrue();

        assertThat(loads.byNumber(ONE, ADDRESS)).isTrue();
        assertThat(titleOn(ONE)).isEqualTo("Mine");
    }

    @Test
    void whatAReportEndedMeanwhileDoesNotComeBack() {
        load(ONE);
        loads.reported(ONE, ADDRESS);

        LoadRecords.Writing writing = loads.writing(ONE, null, null);
        loads.reported(ONE, QUEUE);
        writing.nothingLoaded();

        assertThat(loads.byNumber(ONE, ADDRESS)).isFalse();
    }

    @Test
    void aLaterLoadIsNotUndoneByAnEarlierOneThatLoadedNothing() {
        load(ONE);
        LoadRecords.Writing earlier = loads.writing(ONE, null, null);
        loads.writing(ONE, GlobalPlayer.station("global_svc_901", "Newer", null), ADDRESS).loaded();

        assertThat(earlier.nothingLoaded()).isFalse();

        assertThat(titleOn(ONE)).isEqualTo("Newer");
    }

    @Test
    void theFollowersOfALeaderHoldItsLoadUnderItsTitleWithoutAMark() {
        loads.grouped(Topologies.grouped(2, 1, 2));
        load(ONE);
        loads.reported(ONE, ADDRESS);
        assertThat(titleOn(TWO)).isEqualTo("Mine");
        assertThat(loads.byNumber(TWO, ADDRESS)).isFalse();

        loads.reported(ONE, QUEUE);

        assertThat(titleOn(TWO)).isEqualTo("global_svc_901");
    }

    @Test
    void aPlayerThatJoinsTakesItsLeadersTitleOrLosesItsOwn() {
        loads.grouped(Topologies.groups(1, new int[] {1}, new int[] {2}, new int[] {3}));
        load(ONE);
        loads.writing(TWO, GlobalPlayer.station("global_svc_901", "Theirs", null), ADDRESS).loaded();
        load(FakeIds.player(3));

        loads.grouped(Topologies.groups(2, new int[] {1, 2}, new int[] {3}));
        assertThat(titleOn(TWO)).isEqualTo("Mine");
        assertThat(loads.byNumber(TWO, ADDRESS)).isFalse();

        loads.grouped(Topologies.groups(3, new int[] {4, 3}, new int[] {1, 2}));
        assertThat(titleOn(FakeIds.player(3))).isEqualTo("global_svc_901");
    }

    @Test
    void onlyItsOwnNumberIsTitledAndNoTextShowsATitleOrAnAddress() {
        load(ONE);
        Favourite other = GlobalPlayer.station("global_svc_902", "Other", null);

        assertThat(loads.titled(ONE, other)).isSameAs(other);
        assertThat(List.of(loads.toString())).containsExactly("LoadRecords[players=1]");
    }
}
