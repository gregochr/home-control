package org.gregochr.home.history.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Snapshots and gaps: it never pretends to know. */
class SnapshotTest {

    private static final String LOUNGE = "rooms/lounge";
    private static final String STUDY = "rooms/study";
    private static final String HOME = "household/home";

    @TempDir
    Path folder;

    private static String home(boolean online) {
        return Fixture.state("{\"online\":" + online + "}", "null");
    }

    private static String art(int volume, String art) {
        return Fixture.state("{\"volume\":" + volume + ",\"art\":" + art + "}", "null");
    }

    private static List<String> reasons(HistoryStore store) throws StoreException {
        return store.gaps().stream().map(Gap::reason).toList();
    }

    @Test
    void theFirstSnapshotStoresEachResourceAsFoundWithItsGap() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 3, HOME, home(true), LOUNGE, art(5, "\"a1\""),
                STUDY, Fixture.state("null", "null"));

            assertThat(Fixture.lines(store)).containsExactly(HOME + " snapshot 3 0", LOUNGE + " snapshot 3 0",
                STUDY + " snapshot 3 0");
            // found, as each is first said, with no moment it was ever surely otherwise
            assertThat(store.events(0, 10)).extracting(StoredEvent::found).containsExactly("{\"online\":null}",
                "{\"volume\":null}", null);
            assertThat(store.events(0, 10).get(1).data()).isEqualTo(art(5, "\"a1\""));
            assertThat(store.gaps()).containsExactly(
                new Gap("sonos", "2027-01-10T08:00:00.000Z", "2027-01-10T08:00:00.000Z", "first"));
        }
    }

    @Test
    void aSnapshotAtExactlyTheSavedPositionIsNoGap() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 3, LOUNGE, art(5, "\"a1\""));
            store.disconnected(Fixture.SONOS);
            fixture.advance(Duration.ofMinutes(5));
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 3, LOUNGE, art(5, "\"a1\""));

            assertThat(reasons(store)).containsExactly("first");
            assertThat(store.events(0, 10)).hasSize(1);
        }
    }

    @Test
    void aSnapshotFurtherOnInTheSameEpochIsAGapAndItsChangesHappenedSinceTheStreamWasLastHeard() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 3, LOUNGE, art(5, "\"a1\""));
            fixture.advance(Duration.ofSeconds(30));
            store.heartbeat(Fixture.SONOS, fixture.clock.instant());
            store.disconnected(Fixture.SONOS);
            fixture.advance(Duration.ofMinutes(20));
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 900, LOUNGE, art(8, "\"a1\""));

            assertThat(store.gaps()).last().isEqualTo(new Gap("sonos", "2027-01-10T08:00:30.000Z",
                "2027-01-10T08:20:30.000Z", "too-far-behind"));
            assertThat(store.events(0, 10)).last().satisfies(row -> {
                assertThat(row.origin()).isEqualTo("snapshot");
                assertThat(row.found()).isEqualTo("{\"volume\":\"2027-01-10T08:00:30.000Z\"}");
            });
        }
    }

    @Test
    void aSnapshotAfterAnUnreadableEventInTheSameEpochSaysSoOnceAndThenNoLonger() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 3);
            store.unreadable(Fixture.SONOS);
            fixture.advance(Duration.ofSeconds(1));
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 4);
            fixture.advance(Duration.ofSeconds(1));
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 9);

            assertThat(reasons(store)).containsExactly("first", "unreadable-event", "too-far-behind");
        }
    }

    @Test
    void afterAServiceRestartNothingIsLiveNothingIsRemovedAndNewArtIsNoChange() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 3, HOME, home(true), LOUNGE, art(5, "\"a1\""),
                STUDY, art(20, "null"));
            fixture.advance(Duration.ofSeconds(10));
            store.heartbeat(Fixture.SONOS, fixture.clock.instant());
            fixture.advance(Duration.ofMinutes(10));
            fixture.snapshot(store, Fixture.SONOS, "epoch-two", 1, HOME, home(true));
            fixture.advance(Duration.ofSeconds(2));
            store.event(fixture.header(Fixture.SONOS, "state", "epoch-two", 2, LOUNGE), art(5, "\"b7\""));
            store.event(fixture.header(Fixture.SONOS, "state", "epoch-two", 3, STUDY), art(25, "null"));
            store.event(fixture.header(Fixture.SONOS, "state", "epoch-two", 4, LOUNGE), art(6, "\"b7\""));

            assertThat(Fixture.lines(store)).containsExactly(HOME + " snapshot 3 0", LOUNGE + " snapshot 3 0",
                STUDY + " snapshot 3 0", HOME + " snapshot 1 0", LOUNGE + " live 2 0",
                STUDY + " live 3 0", LOUNGE + " live 4 0");
            assertThat(store.events(0, 10)).extracting(StoredEvent::found).containsExactly("{\"online\":null}",
                "{\"volume\":null}", "{\"volume\":null}", null, null,
                "{\"volume\":\"2027-01-10T08:00:10.000Z\"}", null);
            assertThat(reasons(store)).containsExactly("first", "service-restarted");
        }
    }

    @Test
    void onlyGoneSaysARoomLeftAndNumbersThatAreTheSameAreNoChange() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.HUE, Fixture.EPOCH, 1, LOUNGE,
                Fixture.state("{\"on\":true,\"brightness\":20,\"xy\":[1,2]}", "null"));
            fixture.snapshot(store, Fixture.HUE, "epoch-two", 1, LOUNGE,
                Fixture.state("{\"xy\":[1.0,2],\"brightness\":20.0,\"on\":true}", "null"));
            fixture.snapshot(store, Fixture.HUE, "epoch-three", 1);
            assertThat(store.events(0, 10)).extracting(StoredEvent::found).last().isNull();

            fixture.snapshot(store, Fixture.HUE, "epoch-four", 1, LOUNGE,
                Fixture.state("{\"online\":false,\"gone\":true}", "null"));
            assertThat(store.events(0, 10)).hasSize(3).last().satisfies(row -> assertThat(row.found())
                .contains("\"gone\""));
        }
    }

    @Test
    void aClockThatSteppedBackStillGivesAGapThatRunsForwards() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 3);
            fixture.clock.jumpTo(Fixture.START.minus(Duration.ofHours(1)));
            fixture.snapshot(store, Fixture.SONOS, "epoch-two", 1);

            assertThat(store.gaps()).last().isEqualTo(new Gap("sonos", "2027-01-10T07:00:00.000Z",
                "2027-01-10T08:00:00.000Z", "service-restarted"));
        }
    }

    @Test
    void lastHeardIsSavedAtMostOnceAMinuteAndAtADisconnect() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            store.heartbeat(Fixture.SONOS, fixture.clock.instant());
            assertThat(store.followed(Fixture.SONOS)).isEmpty();
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 3);
            fixture.advance(Duration.ofSeconds(59));
            store.heartbeat(Fixture.SONOS, fixture.clock.instant());
            assertThat(fixture.query("SELECT last_heard FROM stream")).isEqualTo("2027-01-10T08:00:00.000Z");
            fixture.advance(Duration.ofSeconds(1));
            store.heartbeat(Fixture.SONOS, fixture.clock.instant());
            assertThat(fixture.query("SELECT last_heard FROM stream")).isEqualTo("2027-01-10T08:01:00.000Z");
            fixture.advance(Duration.ofSeconds(15));
            store.heartbeat(Fixture.SONOS, fixture.clock.instant());
            assertThat(store.followed(Fixture.SONOS)).map(Followed::connected).contains(true);
            fixture.advance(Duration.ofSeconds(15));
            store.disconnected(Fixture.SONOS);

            assertThat(store.followed(Fixture.SONOS)).contains(
                new Followed("sonos", Fixture.EPOCH, 3, "2027-01-10T08:01:15.000Z", false));
        }
    }

    @Test
    void aGapAfterTheHistoryRestartsStartsWhereTheFileLastHeard() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 3);
        }
        fixture.advance(Duration.ofHours(2));
        try (HistoryStore store = fixture.opened()) {
            store.disconnected(Fixture.SONOS);
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 700);

            assertThat(store.gaps()).last().isEqualTo(new Gap("sonos", "2027-01-10T08:00:00.000Z",
                "2027-01-10T10:00:00.000Z", "too-far-behind"));
        }
    }

    @Test
    void aSnapshotWithoutResourcesIsRefused() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            for (String data : List.of("{}", "not json", "[1]", "{\"resources\":1}")) {
                EventHeader header = fixture.header(Fixture.SONOS, "snapshot", Fixture.EPOCH, 1, null);
                assertThatThrownBy(() -> store.snapshot(header, data))
                    .isInstanceOf(IllegalArgumentException.class);
            }
            assertThat(store.gaps()).isEmpty();
        }
    }
}
