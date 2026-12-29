package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.GlobalPlayer;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * The addresses each player was sent, and which of them its reports pick (docs/STEP-12B.md section 3).
 *
 * <p>A row of the table is a story of loads: {@code +A} sends it, {@code =A} is its outcome "loaded", {@code -A} its
 * outcome "nothing loaded", {@code >A} the speaker's report of its address, {@code >q} a report of other media and
 * {@code t} ten seconds. A is station 901 called "A", B station 902 called "B", C station 901 called "C", and F a
 * favourite of station 901.
 */
class LoadRecordsTest {

    private static final PlayerId ONE = FakeIds.player(1);
    private static final PlayerId TWO = FakeIds.player(2);
    private static final String QUEUE = "x-rincon-queue:queue#0";
    private static final String FIRST = "global_svc_901";
    private static final String SECOND = "global_svc_902";

    private final AtomicLong nanos = new AtomicLong();
    private final LoadRecords loads = new LoadRecords();
    private final Map<String, LoadRecords.Writing> sent = new HashMap<>();
    private String last;

    LoadRecordsTest() {
        loads.clockedBy(nanos::get);
    }

    private static Favourite station(String number, String title) {
        return GlobalPlayer.station(number, title, null);
    }

    /** What the speaker says of an address it was sent: its own flags and account part. */
    private static String reportedAs(String number) {
        return "x-sonosapi-stream:" + number + "?sid=279&flags=40&sn=1";
    }

    private String titleOn(PlayerId player, String number) {
        return loads.titled(player, station(number, "")).title();
    }

    private boolean number(PlayerId player) {
        return loads.byNumber(player, last);
    }

    private void load(PlayerId player, String number, String title) {
        loads.writing(player, station(number, title), GlobalPlayer.uri(number)).loaded();
    }

    private void reports(PlayerId player, String address) {
        last = address;
        loads.reported(player, address);
    }

    private void step(String step) {
        if ("t".equals(step)) {
            nanos.addAndGet(Duration.ofSeconds(10).toNanos());
            return;
        }
        String name = step.substring(1);
        String number = "B".equals(name) ? SECOND : FIRST;
        switch (step.charAt(0)) {
            case '+' -> sent.put(name, "F".equals(name)
                ? loads.writing(ONE, null, reportedAs(number))
                : loads.writing(ONE, station(number, name), GlobalPlayer.uri(number)));
            case '=' -> sent.get(name).loaded();
            case '-' -> sent.get(name).nothingLoaded();
            default -> reports(ONE, "q".equals(name) ? QUEUE : reportedAs(number));
        }
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
        // story, a play by number is said, station 901's title, station 902's title
        "+A =A >A, true, A, -",
        "+A =A >A +B =B, true, A, B",
        "+A =A >A +B =B >B, true, A, B",
        "+A =A >A +B -B, true, A, -",
        "+A +B +C >B >A, true, C, B",
        "+A =A +B =B +C =C >B >A, true, C, B",
        "+A =A >A +C -C, true, A, -",
        "+A =A >A +C -C +B -B, true, A, -",
        "+A =A >A +F =F, false, A, -",
        "+A =A >A +F -F, true, A, -",
        "+F =F >F +A, true, A, -",
        "+F >F +A -A, false, -, -",
        "+A =A >A +B >q, false, -, B",
        "+A =A >q, false, A, -",
        "+A +B =B >q >B -A, true, -, B",
        "+A =A >A +B =B >B >A, true, A, B",
        "+A =A >A +B =B >B t >A, false, -, -",
        "+A =A >A t +B =B >B >A, true, A, B",
        "+A =A >A +B =B >q, false, -, B",
        "+A >A +B +C -B -C, true, A, -",
    })
    void reportsPickTheLoadTheyName(String story, boolean number, String first, String second) {
        for (String step : story.split(" ")) {
            step(step);
        }

        assertThat(number(ONE)).isEqualTo(number);
        assertThat(titleOn(ONE, FIRST)).isEqualTo("-".equals(first) ? FIRST : first);
        assertThat(titleOn(ONE, SECOND)).isEqualTo("-".equals(second) ? SECOND : second);
    }

    @Test
    void aSendsOutcomeTakesAwayOnlyItsOwnNote() {
        String relayed = "x-rincon-mp3radio://127.0.0.1:1/radio/y";
        LoadRecords.Writing writing = loads.writing(ONE, station(FIRST, "Relayed"), relayed);
        writing.alsoSending(GlobalPlayer.uri(FIRST));

        assertThat(writing.nothingLoaded()).isTrue();
        assertThat(writing.nothingLoaded()).isFalse();

        assertThat(titleOn(ONE, FIRST)).isEqualTo("Relayed");
        assertThat(loads.byNumber(ONE, reportedAs(FIRST))).isFalse();
    }

    @Test
    void anAddressNobodyKnowsNotesNothing() {
        LoadRecords.Writing writing = loads.writing(ONE, null, null);

        assertThat(writing.nothingLoaded()).isFalse();
        assertThat(loads).hasToString("LoadRecords[players=0]");
    }

    @Test
    void anUnknownAddressAfterAKnownOneLeavesTheOutcomeNothingToTakeAway() {
        LoadRecords.Writing writing = loads.writing(ONE, station(FIRST, "A"), GlobalPlayer.uri(FIRST));
        writing.alsoSending(null);

        assertThat(writing.nothingLoaded()).isFalse();
        assertThat(titleOn(ONE, FIRST)).isEqualTo("A");
    }

    @Test
    void theRelaysNameAndTheStationsOwnAddressAreTwoAddresses() {
        String name = "x-rincon-mp3radio://127.0.0.1:1/radio/global_svc_901";
        loads.writing(ONE, station(FIRST, "A"), name).loaded();

        assertThat(loads.byNumber(ONE, name)).isTrue();
        assertThat(loads.byNumber(ONE, reportedAs(FIRST))).isFalse();
    }

    @Test
    void anAddressThePlayerAlreadyReportsIsReportedWhenTheLoadIsOut() {
        reports(ONE, reportedAs(FIRST));
        load(ONE, FIRST, "A");

        reports(ONE, QUEUE);

        assertThat(titleOn(ONE, FIRST)).isEqualTo(FIRST);
    }

    @Test
    void eightNotesAreKeptAndTheNinthPushesOutTheOldest() {
        load(ONE, SECOND, "Oldest");
        for (int press = 2; press <= LoadRecords.KEPT; press++) {
            load(ONE, FIRST, "press " + press);
        }
        assertThat(titleOn(ONE, SECOND)).isEqualTo("Oldest");

        load(ONE, FIRST, "ninth");

        assertThat(titleOn(ONE, SECOND)).isEqualTo(SECOND);
        assertThat(titleOn(ONE, FIRST)).isEqualTo("ninth");
    }

    @Test
    void theFollowersOfALeaderHoldItsLoadUnderItsTitleWithoutAMark() {
        loads.grouped(Topologies.grouped(2, 1, 2));
        load(ONE, FIRST, "Mine");
        reports(ONE, reportedAs(FIRST));

        assertThat(titleOn(TWO, FIRST)).isEqualTo("Mine");
        assertThat(loads.byNumber(TWO, reportedAs(FIRST))).isFalse();
    }

    @Test
    void onlyAPlayersOwnReportEndsItsNotes() {
        loads.grouped(Topologies.grouped(2, 1, 2));
        load(ONE, FIRST, "Mine");
        reports(ONE, reportedAs(FIRST));
        reports(ONE, QUEUE);
        reports(ONE, "x-rincon:" + TWO.uuid());

        loads.grouped(Topologies.groups(3, new int[] {1}, new int[] {2}));

        assertThat(titleOn(ONE, FIRST)).isEqualTo(FIRST);
        assertThat(titleOn(TWO, FIRST)).isEqualTo("Mine");
        reports(TWO, QUEUE);
        assertThat(titleOn(TWO, FIRST)).isEqualTo(FIRST);
    }

    @Test
    void aPlayerThatJoinsTakesItsLeadersNotesInPlaceOfItsOwn() {
        loads.grouped(Topologies.groups(1, new int[] {1}, new int[] {2}, new int[] {3}));
        load(ONE, FIRST, "Mine");
        load(TWO, FIRST, "Theirs");
        load(FakeIds.player(3), FIRST, "Third");

        loads.grouped(Topologies.groups(2, new int[] {1, 2}, new int[] {3}));
        assertThat(titleOn(TWO, FIRST)).isEqualTo("Mine");
        assertThat(loads.byNumber(TWO, reportedAs(FIRST))).isFalse();

        loads.grouped(Topologies.groups(3, new int[] {4, 3}, new int[] {1, 2}));
        assertThat(titleOn(FakeIds.player(3), FIRST)).isEqualTo(FIRST);
    }

    @Test
    void aHouseholdReadThatMovesNobodyChangesNothing() {
        load(ONE, FIRST, "Mine");
        loads.grouped(Topologies.groups(1, new int[] {1}, new int[] {2}));
        assertThat(loads.byNumber(ONE, reportedAs(FIRST))).isTrue();

        loads.grouped(Topologies.grouped(2, 1, 2));
        loads.reported(ONE, reportedAs(FIRST));
        // It left before the household read says so, and reports what it now plays.
        loads.reported(TWO, QUEUE);
        loads.grouped(Topologies.grouped(3, 1, 2));

        assertThat(titleOn(TWO, FIRST)).isEqualTo(FIRST);
    }

    @Test
    void onlyItsOwnNumberIsTitledAndNoTextShowsATitleOrAnAddress() {
        load(ONE, FIRST, "Mine");
        Favourite other = station(SECOND, "Other");

        assertThat(loads.titled(ONE, other)).isSameAs(other);
        assertThat(loads.byNumber(ONE, null)).isFalse();
        assertThat(loads.byNumber(ONE, QUEUE)).isFalse();
        assertThat(loads.byNumber(TWO, reportedAs(FIRST))).isFalse();
        assertThat(List.of(loads.toString())).containsExactly("LoadRecords[players=1]");
    }
}
