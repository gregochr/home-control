package org.gregochr.home.history.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A running ramp is stored every 30 s; everything else is stored. */
class ThinningTest {

    private static final String LOUNGE = "rooms/lounge";
    private static final String ZONE = "zones/reading_corner";
    private static final int HALF_AN_HOUR = 1_800;

    @TempDir
    Path folder;

    private static String light(int brightness, String command, String phase, int failures) {
        String ramp = command == null ? "null"
            : "{\"commandId\":\"" + command + "\",\"state\":\"" + phase + "\",\"failures\":" + failures + "}";
        return Fixture.state("{\"on\":true,\"brightness\":" + brightness + ",\"mirek\":" + (300 + brightness % 5)
            + "}", ramp);
    }

    private static String light(int brightness) {
        return light(brightness, "ramp-1", "running", 0);
    }

    private static HistoryStore started(Fixture fixture) throws StoreException {
        HistoryStore store = fixture.opened();
        fixture.snapshot(store, Fixture.HUE, Fixture.EPOCH, 0);
        return store;
    }

    private static void hue(Fixture fixture, HistoryStore store, long seq, String resource, String data)
            throws StoreException {
        fixture.advance(Duration.ofSeconds(1));
        fixture.state(store, Fixture.HUE, seq, resource, data);
    }

    @Test
    void aHalfHourRampOnARoomAndItsZoneIsStoredEveryThirtySecondsThroughARestartAndALongCut() throws Exception {
        Fixture fixture = new Fixture(folder);
        long seq = 0;
        HistoryStore store = started(fixture);
        for (int second = 0; second < 600; second++) {
            hue(fixture, store, ++seq, LOUNGE, light(1));
            hue(fixture, store, ++seq, ZONE, light(second % 90 + 1, null, null, 0));
            fixture.clock.jumpTo(fixture.clock.instant().minusSeconds(1));
        }
        // stopped in the middle, and cut off for 20 minutes
        store.close();
        fixture.advance(Duration.ofMinutes(20));
        seq += 2_000;
        try (HistoryStore again = fixture.opened()) {
            fixture.snapshot(again, Fixture.HUE, Fixture.EPOCH, seq, LOUNGE, light(70), ZONE, light(70));
            for (int second = 0; second < HALF_AN_HOUR - 600; second++) {
                hue(fixture, again, ++seq, LOUNGE, light(second % 90 + 2));
                fixture.clock.jumpTo(fixture.clock.instant().minusSeconds(1));
                hue(fixture, again, ++seq, ZONE, light(second % 90 + 2, null, null, 0));
            }
            hue(fixture, again, ++seq, LOUNGE, light(100, null, null, 0));
            hue(fixture, again, ++seq, ZONE, light(100, null, null, 0));

            List<StoredEvent> lounge = again.events(0, 10_000).stream()
                .filter(row -> LOUNGE.equals(row.header().resource())).toList();
            long received = 600 + (HALF_AN_HOUR - 600) + 1 + 1;
            long leftOut = lounge.stream().mapToLong(StoredEvent::thinned).sum();
            assertThat(lounge.size() + leftOut).isEqualTo(received);
            // one each 30 s of each part, the first, the one held at each end and the last
            assertThat(lounge.size()).isBetween(60, 70);
            assertThat(lounge).last().satisfies(row -> assertThat(row.data()).isEqualTo(light(100, null, null, 0)));
            assertThat(lounge.get(lounge.size() - 2).data()).contains("ramp-1");
            long zone = again.events(0, 10_000).stream().filter(row -> ZONE.equals(row.header().resource())).count();
            assertThat(zone).isBetween(60L, 70L);
            assertThat(again.gaps()).extracting(Gap::reason).containsExactly("first", "too-far-behind");
        }
    }

    @Test
    void whatIsHeldBackIsStoredWhenTheRampEndsWithItsCount() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            for (int i = 1; i <= 4; i++) {
                hue(fixture, store, i, LOUNGE, light(i));
            }
            assertThat(Fixture.lines(store)).containsExactly(LOUNGE + " live 1 0");
            assertThat(store.followed(Fixture.HUE)).map(Followed::seq).contains(4L);
            hue(fixture, store, 5, LOUNGE, light(4, null, null, 0));

            assertThat(Fixture.lines(store)).containsExactly(LOUNGE + " live 1 0", LOUNGE + " live 4 2",
                LOUNGE + " live 5 0");
            assertThat(fixture.query("SELECT count(*) FROM held")).isEqualTo("0");
        }
    }

    @Test
    void theThirtySecondsRunFromTheLastStoredOne() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            hue(fixture, store, 1, LOUNGE, light(1));
            fixture.advance(Duration.ofSeconds(28));
            hue(fixture, store, 2, LOUNGE, light(2));
            hue(fixture, store, 3, LOUNGE, light(3));
            fixture.advance(Duration.ofSeconds(1));

            assertThat(Fixture.lines(store)).containsExactly(LOUNGE + " live 1 0", LOUNGE + " live 3 1");
        }
    }

    @Test
    void anyOtherChangeIsStoredAtOnceAfterTheOneHeldBack() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            hue(fixture, store, 1, LOUNGE, light(1));
            hue(fixture, store, 2, LOUNGE, light(2));
            hue(fixture, store, 3, LOUNGE, light(3, "ramp-1", "running", 1));
            hue(fixture, store, 4, LOUNGE, light(4, "ramp-1", "ending", 1));
            hue(fixture, store, 5, LOUNGE, light(5, "ramp-2", "ending", 1));

            assertThat(Fixture.lines(store)).containsExactly(LOUNGE + " live 1 0", LOUNGE + " live 2 0",
                LOUNGE + " live 3 0", LOUNGE + " live 4 0", LOUNGE + " live 5 0");
        }
    }

    @Test
    void aStateThatReportsNothingOrCannotBeReadIsWhatTheNextOneIsComparedWith() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            hue(fixture, store, 1, LOUNGE, light(1));
            hue(fixture, store, 2, LOUNGE, Fixture.state("null", "null"));
            hue(fixture, store, 3, LOUNGE, light(2));
            hue(fixture, store, 4, LOUNGE, "not json");
            hue(fixture, store, 5, LOUNGE, light(3));

            assertThat(Fixture.lines(store)).containsExactly(LOUNGE + " live 1 0", LOUNGE + " live 2 0",
                LOUNGE + " live 3 0", LOUNGE + " live 4 0", LOUNGE + " live 5 0");
        }
    }

    @Test
    void volumeStepsAreThinnedAndATrackChangeAmongThemIsStored() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 0);
            int[] volumes = {30, 29, 28, 27};
            String[] tracks = {"Invented Song", "Invented Song", "Another Song", "Another Song"};
            for (int i = 0; i < volumes.length; i++) {
                fixture.advance(Duration.ofSeconds(1));
                fixture.state(store, Fixture.SONOS, i + 1, LOUNGE, Fixture.fading(volumes[i], tracks[i], "ramp-9"));
            }

            assertThat(Fixture.lines(store)).containsExactly(LOUNGE + " live 1 0", LOUNGE + " live 2 0",
                LOUNGE + " live 3 0");
        }
    }

    @Test
    void theHeldOneIsStoredBeforeAPauseAndByASnapshotOfANewEpoch() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            hue(fixture, store, 1, LOUNGE, light(1));
            hue(fixture, store, 2, LOUNGE, light(2));
            store.paused(Fixture.HUE);
            assertThat(Fixture.lines(store)).containsExactly(LOUNGE + " live 1 0", LOUNGE + " live 2 0");
            assertThat(store.followed(Fixture.HUE)).map(Followed::connected).contains(false);

            hue(fixture, store, 3, LOUNGE, light(3));
            hue(fixture, store, 4, LOUNGE, light(4));
            fixture.snapshot(store, Fixture.HUE, "epoch-two", 1, LOUNGE, light(4));

            assertThat(Fixture.lines(store)).containsExactly(LOUNGE + " live 1 0", LOUNGE + " live 2 0",
                LOUNGE + " live 4 1", LOUNGE + " snapshot 1 0");
        }
    }

    @Test
    void aStopStoresTheHeldOneAndARunThatWasNotStoppedKeepsItForTheNext() throws Exception {
        Fixture fixture = new Fixture(folder);
        HistoryStore store = started(fixture);
        hue(fixture, store, 1, LOUNGE, light(1));
        hue(fixture, store, 2, LOUNGE, light(2));
        try (HistoryStore next = fixture.opened()) {
            assertThat(Fixture.lines(next)).hasSize(1);
            hue(fixture, next, 3, LOUNGE, light(3));
        }
        try (HistoryStore last = fixture.opened()) {
            assertThat(Fixture.lines(last)).containsExactly(LOUNGE + " live 1 0", LOUNGE + " live 3 1");
        }
        store.close();
    }

    @Test
    void aTimeThatSteppedBackIsStored() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            hue(fixture, store, 1, LOUNGE, light(1));
            fixture.clock.jumpTo(Fixture.START.minus(Duration.ofHours(1)));
            fixture.state(store, Fixture.HUE, 2, LOUNGE, light(2));

            assertThat(Fixture.lines(store)).containsExactly(LOUNGE + " live 1 0", LOUNGE + " live 2 0");
        }
    }

    @Test
    void skippedNumbersSurviveThinning() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            hue(fixture, store, 1, LOUNGE, light(1));
            hue(fixture, store, 3, LOUNGE, light(2));
            hue(fixture, store, 6, LOUNGE, light(3));
            hue(fixture, store, 10, LOUNGE, light(4));
            hue(fixture, store, 11, LOUNGE, light(5));
            hue(fixture, store, 15, LOUNGE, light(5, null, null, 0));

            long skipped = store.events(0, 10).stream().mapToLong(StoredEvent::skipped).sum();
            assertThat(skipped).isEqualTo(1 + 2 + 3 + 3);
        }
    }

    @Test
    void aZoneIsNotThinnedOnceNoRampRunsOrIfMoreThanALevelMoved() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            hue(fixture, store, 1, ZONE, light(1, null, null, 0));
            hue(fixture, store, 2, LOUNGE, light(1));
            hue(fixture, store, 3, ZONE, Fixture.state("{\"on\":false,\"brightness\":1,\"mirek\":301}", "null"));
            hue(fixture, store, 4, LOUNGE, light(1, null, null, 0));
            hue(fixture, store, 5, ZONE, Fixture.state("{\"on\":false,\"brightness\":9,\"mirek\":301}", "null"));

            assertThat(Fixture.lines(store)).hasSize(5);
        }
    }

    @Test
    void anyWriteOfTheServiceStoresWhatHasBeenHeldForMoreThanThirtySeconds() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            hue(fixture, store, 1, LOUNGE, light(1));
            hue(fixture, store, 2, LOUNGE, light(2));
            fixture.advance(Duration.ofSeconds(30));
            fixture.state(store, Fixture.HUE, 3, ZONE, light(9, null, null, 0));
            assertThat(fixture.query("SELECT count(*) FROM held")).isEqualTo("1");
            fixture.advance(Duration.ofSeconds(1));
            store.heartbeat(Fixture.HUE, fixture.clock.instant());
            fixture.advance(Duration.ofMinutes(1));
            store.heartbeat(Fixture.HUE, fixture.clock.instant());

            assertThat(fixture.query("SELECT count(*) FROM held")).isEqualTo("0");
            assertThat(Fixture.lines(store)).contains(LOUNGE + " live 2 0");
        }
    }

    @Test
    void whatIsHeldFromATimeTheClockHasSinceSteppedBackOverIsStored() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            hue(fixture, store, 1, LOUNGE, light(1));
            hue(fixture, store, 2, LOUNGE, light(2));
            assertThat(fixture.query("SELECT count(*) FROM held")).isEqualTo("1");
            fixture.clock.jumpTo(Fixture.START.minus(Duration.ofHours(1)));
            fixture.state(store, Fixture.HUE, 3, ZONE, light(9, null, null, 0));

            assertThat(fixture.query("SELECT count(*) FROM held")).isEqualTo("0");
        }
    }

    @Test
    void theFirstStateOfAResourceInARunIsStoredThoughOnlyALevelMoved() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            hue(fixture, store, 1, LOUNGE, light(1));
            fixture.snapshot(store, Fixture.HUE, "epoch-two", 1, ZONE, light(9, null, null, 0));
            fixture.advance(Duration.ofSeconds(1));
            store.event(fixture.header(Fixture.HUE, "state", "epoch-two", 2, ZONE), light(8));
            // the same as last stored, so nothing is found to force it in
            store.event(fixture.header(Fixture.HUE, "state", "epoch-two", 3, LOUNGE), light(1));

            assertThat(Fixture.lines(store)).contains(LOUNGE + " live 3 0");
        }
    }

    @Test
    void theRampOfAResourceThatASnapshotNoLongerHasIsNotRunning() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            hue(fixture, store, 1, ZONE, light(1));
            hue(fixture, store, 2, LOUNGE, light(1, null, null, 0));
            fixture.snapshot(store, Fixture.HUE, Fixture.EPOCH, 2, LOUNGE, light(1, null, null, 0));
            hue(fixture, store, 3, LOUNGE, light(2, null, null, 0));

            assertThat(Fixture.lines(store)).contains(LOUNGE + " live 3 0");
        }
    }

    @Test
    void aLevelFoundChangedIsNeverHeldBack() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            hue(fixture, store, 1, LOUNGE, light(1));
            fixture.snapshot(store, Fixture.HUE, "epoch-two", 1, LOUNGE, Fixture.state("null", "null"));
            fixture.advance(Duration.ofSeconds(1));
            store.event(fixture.header(Fixture.HUE, "state", "epoch-two", 2, LOUNGE),
                Fixture.state("{\"unknown\":[\"brightness\"]}", "{\"commandId\":\"ramp-2\"}"));
            fixture.advance(Duration.ofSeconds(1));
            store.event(fixture.header(Fixture.HUE, "state", "epoch-two", 3, LOUNGE),
                Fixture.state("{\"brightness\":9}", "{\"commandId\":\"ramp-2\"}"));

            assertThat(store.events(0, 10)).last().satisfies(row -> assertThat(row.found())
                .startsWith("{\"brightness\":"));
            assertThat(fixture.query("SELECT count(*) FROM held")).isEqualTo("0");
        }
    }

    /** A ramp that only waits to start moves nothing, so what changes before then is someone's own doing. */
    @Test
    void aScheduledRampNeverThins() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            hue(fixture, store, 1, LOUNGE, light(1, "ramp-1", "scheduled", 0));
            hue(fixture, store, 2, LOUNGE, light(2, "ramp-1", "scheduled", 0));
            hue(fixture, store, 3, LOUNGE, light(3, "ramp-1", "scheduled", 0));
            hue(fixture, store, 4, LOUNGE, light(4, "ramp-1", "scheduled", 0));
            hue(fixture, store, 5, LOUNGE, light(4, "ramp-1", "running", 0));
            hue(fixture, store, 6, LOUNGE, light(5, "ramp-1", "running", 0));

            assertThat(Fixture.lines(store)).containsExactly(LOUNGE + " live 1 0", LOUNGE + " live 2 0",
                LOUNGE + " live 3 0", LOUNGE + " live 4 0", LOUNGE + " live 5 0");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"running", "ending", "a-state-added-later"})
    void anyRampThatIsNotOnlyScheduledThins(String phase) throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            hue(fixture, store, 1, LOUNGE, light(1, "ramp-1", phase, 0));
            hue(fixture, store, 2, LOUNGE, light(2, "ramp-1", phase, 0));
            hue(fixture, store, 3, LOUNGE, light(3, "ramp-1", phase, 0));

            assertThat(Fixture.lines(store)).containsExactly(LOUNGE + " live 1 0");
        }
    }
}
