package org.gregochr.home.history.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

/** What is taken as seen and what as found, at the edges of each rule. */
class MomentsTest {

    private static final String LOUNGE = "rooms/lounge";
    private static final String KITCHEN = "rooms/kitchen";
    private static final String LAST = "SELECT origin || ' ' || coalesce(found, '-') FROM event "
        + "ORDER BY id DESC LIMIT 1";
    private static final String EIGHT = "2027-01-10T08:00:00.000Z";
    private static final String FOUND_AT_EIGHT = "{\"volume\":\"" + EIGHT + "\"}";
    private static final String ROWS = "SELECT count(*) FROM event";

    @TempDir
    Path folder;

    private static String reported(String members) {
        return Fixture.state("{" + members + "}", "null");
    }

    private static String volume(int volume) {
        return reported("\"volume\":" + volume);
    }

    private static HistoryStore atEight(Fixture fixture, String state) throws StoreException {
        HistoryStore store = fixture.opened();
        fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, state, KITCHEN, volume(5));
        fixture.advance(Duration.ofMinutes(5));
        return store;
    }

    private static void event(Fixture fixture, HistoryStore store, long seq, String data) throws StoreException {
        fixture.state(store, Fixture.SONOS, seq, LOUNGE, data);
        fixture.advance(Duration.ofMinutes(5));
    }

    private static void snapshot(Fixture fixture, HistoryStore store, long seq, String lounge)
            throws StoreException {
        fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, seq, LOUNGE, lounge, KITCHEN, volume(5));
    }

    @Test
    void aChangeOfAMemberTheReportBeforeSaidIsSeenNotFound() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture, volume(20))) {
            event(fixture, store, 2, volume(30));

            assertThat(fixture.query(LAST)).isEqualTo("live -");
        }
    }

    @Test
    void aReplayChangesNothingNotEvenWhenTheStreamWasLastHeard() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture, volume(20))) {
            event(fixture, store, 2, volume(30));
            EventHeader old = new EventHeader(Fixture.SONOS, "state", Fixture.EPOCH, 2,
                Fixture.START.minus(Duration.ofHours(1)), LOUNGE, Fixture.EPOCH + "-2");

            store.event(old, volume(99));
            store.disconnected(Fixture.SONOS);

            assertThat(store.followed(Fixture.SONOS)).map(Followed::lastHeard).contains("2027-01-10T08:05:00.000Z");
            assertThat(fixture.query("SELECT reported FROM latest WHERE resource = 'rooms/lounge'"))
                .isEqualTo("{\"volume\":30}");
        }
    }

    @Test
    void aMemberNamedUnknownAfterAGapKeepsTheMomentTheChainBroke() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture, volume(20))) {
            snapshot(fixture, store, 9, reported("\"unknown\":[\"volume\"]"));
            fixture.advance(Duration.ofMinutes(5));
            event(fixture, store, 10, volume(30));

            assertThat(fixture.query(LAST)).isEqualTo("live " + FOUND_AT_EIGHT);
        }
    }

    @Test
    void aMemberSaidEmptyAndStillEmptyAfterAGapIsNotFound() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture, reported("\"volume\":20,\"favourite\":\"one\""))) {
            event(fixture, store, 2, volume(20));
            snapshot(fixture, store, 9, volume(20));

            event(fixture, store, 10, volume(20));
            snapshot(fixture, store, 20, volume(20));

            assertThat(fixture.query("SELECT count(*) FROM event WHERE seq > 1 AND found LIKE '%favourite%'"))
                .isEqualTo("0");
        }
    }

    @Test
    void aSnapshotAtTheSavedPositionFindsWithTheMomentTheStreamWasLastHeard() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture, volume(20))) {
            fixture.state(store, Fixture.SONOS, 2, KITCHEN, volume(6));
            fixture.advance(Duration.ofMinutes(5));

            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 2, LOUNGE, volume(30), KITCHEN, volume(6));

            assertThat(fixture.query(LAST)).isEqualTo("snapshot {\"volume\":\"2027-01-10T08:05:00.000Z\"}");
        }
    }

    @Test
    void afterARestartAChainKeepsTheMomentTheLastRunHeard() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture, volume(20))) {
            event(fixture, store, 2, volume(20));
        }
        fixture.advance(Duration.ofHours(1));
        try (HistoryStore store = fixture.opened()) {
            event(fixture, store, 3, reported("\"unknown\":[\"volume\"]"));
            event(fixture, store, 4, volume(30));

            assertThat(fixture.query(LAST)).isEqualTo("live {\"volume\":\"2027-01-10T08:05:00.000Z\"}");
        }
    }

    @Test
    void anUnknownListThatCannotBeReadSaysNothingSoTheChainBreaks() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture, volume(20))) {
            event(fixture, store, 2, reported("\"volume\":20,\"unknown\":[5]"));
            event(fixture, store, 3, volume(30));

            assertThat(fixture.query(LAST)).startsWith("live {\"volume\":");
        }
    }

    @Test
    void anEventThatIsNoStateLeavesAHeldStateHeldAndTheChainWhole() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, Fixture.fading(20, "a", "c1"));
            fixture.advance(Duration.ofSeconds(1));
            fixture.state(store, Fixture.SONOS, 2, LOUNGE, Fixture.fading(21, "a", "c1"));

            store.event(fixture.header(Fixture.SONOS, "command", Fixture.EPOCH, 3, LOUNGE), volume(99));

            assertThat(fixture.query("SELECT count(*) FROM held")).isEqualTo("1");
            fixture.state(store, Fixture.SONOS, 4, LOUNGE, Fixture.state("{\"volume\":40}", "null"));
            assertThat(fixture.query(LAST)).isEqualTo("live -");
        }
    }

    @Test
    void anUnreadableStateStoresWhatWasHeldBeforeIt() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, Fixture.fading(20, "a", "c1"));
            fixture.advance(Duration.ofSeconds(1));
            fixture.state(store, Fixture.SONOS, 2, LOUNGE, Fixture.fading(21, "a", "c1"));

            fixture.state(store, Fixture.SONOS, 3, LOUNGE, "not json");

            assertThat(store.events(0, 10)).extracting(row -> row.header().seq()).containsExactly(1L, 2L, 3L);
            assertThat(fixture.query("SELECT count(*) FROM held")).isEqualTo("0");
        }
    }

    @Test
    void anUnreadableEventOfAServiceNeverStoredIsNoFault() throws Exception {
        Fixture fixture = new Fixture(folder);
        ListAppender<ILoggingEvent> logged = new ListAppender<>();
        Logger logger = (Logger) LoggerFactory.getLogger("org.gregochr.home.history");
        logged.start();
        logger.addAppender(logged);
        try (HistoryStore store = fixture.opened()) {
            store.unreadable(Fixture.HUE);
        } finally {
            logger.detachAppender(logged);
        }
        assertThat(logged.list).isEmpty();
    }

    @Test
    void theFirstStateOfAResourceInARunIsStoredThoughNothingMoved() throws Exception {
        Fixture fixture = new Fixture(folder);
        String same = Fixture.fading(20, "a", "c1");
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, same, KITCHEN, same);
            fixture.advance(Duration.ofSeconds(1));
            fixture.snapshot(store, Fixture.SONOS, "epoch-two", 1, KITCHEN, same);

            store.event(fixture.header(Fixture.SONOS, "state", "epoch-two", 2, LOUNGE), same);

            assertThat(fixture.query("SELECT count(*) FROM event WHERE epoch = 'epoch-two' "
                + "AND resource = 'rooms/lounge'")).isEqualTo("1");
        }
    }

    @Test
    void whatAHeldStateSaidIsWhatIsKnown() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, Fixture.fading(20, "a", "c1"));
            fixture.advance(Duration.ofSeconds(1));
            fixture.state(store, Fixture.SONOS, 2, LOUNGE, Fixture.fading(30, "a", "c1"));

            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 9, LOUNGE, Fixture.fading(30, "a", "c1"));

            assertThat(fixture.query("SELECT count(*) FROM event WHERE seq > 1 AND found IS NOT NULL"))
                .isEqualTo("0");
        }
    }

    @Test
    void aRampingResourceMissingFromASnapshotNoLongerThinsTheOthers() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            String dim = reported("\"brightness\":10");
            fixture.snapshot(store, Fixture.HUE, Fixture.EPOCH, 1, LOUNGE, dim,
                KITCHEN, Fixture.fading(20, "a", "c1"));
            fixture.advance(Duration.ofSeconds(1));
            fixture.snapshot(store, Fixture.HUE, Fixture.EPOCH, 1, LOUNGE, dim);
            fixture.advance(Duration.ofSeconds(1));

            fixture.state(store, Fixture.HUE, 2, LOUNGE, reported("\"brightness\":11"));

            assertThat(fixture.query("SELECT count(*) FROM held")).isEqualTo("0");
        }
    }

    @Test
    void aSnapshotThatChangesNothingStillMakesTheChainWhole() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture, volume(20))) {
            snapshot(fixture, store, 9, volume(20));
            fixture.advance(Duration.ofMinutes(5));

            event(fixture, store, 10, volume(30));

            assertThat(fixture.query(LAST)).isEqualTo("live -");
        }
    }

    @Test
    void aSnapshotWithoutReportedMembersAddsNothing() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture, volume(20))) {
            snapshot(fixture, store, 1, "{\"reported\":null}");

            assertThat(fixture.query(ROWS)).isEqualTo("2");
        }
    }

    @Test
    void aSecondFindAtOnePositionIsKeptAsKnownAndStoredAtTheNext() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture, volume(20))) {
            snapshot(fixture, store, 1, volume(30));
            assertThat(fixture.query(ROWS)).isEqualTo("2");

            snapshot(fixture, store, 5, volume(30));

            assertThat(fixture.query(ROWS)).isEqualTo("3");
            assertThat(fixture.query(LAST)).isEqualTo("snapshot -");
        }
    }

    @Test
    void artAloneIsNoReasonToStoreAState() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture, reported("\"volume\":20,\"art\":\"a\""))) {
            snapshot(fixture, store, 9, reported("\"volume\":20,\"art\":\"b\""));

            assertThat(fixture.query(ROWS)).isEqualTo("2");
        }
    }

    @Test
    void aMemberNamedUnknownIsNotComparedWithWhatIsStored() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture, volume(20))) {
            event(fixture, store, 2, reported("\"unknown\":[\"volume\"]"));

            snapshot(fixture, store, 9, reported("\"unknown\":[\"volume\"]"));

            assertThat(fixture.query(ROWS)).isEqualTo("3");
        }
    }

    @Test
    void aSnapshotThatOnlyChangesWhatIsUnknownIsStored() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture, volume(20))) {
            snapshot(fixture, store, 9, reported("\"volume\":20,\"unknown\":[\"track\"]"));

            assertThat(fixture.query(ROWS)).isEqualTo("3");
        }
    }

    @Test
    void aSnapshotAfterAStateThatCouldNotBeReadIsStored() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture, volume(20))) {
            event(fixture, store, 2, "not json");

            snapshot(fixture, store, 9, volume(20));

            assertThat(store.events(0, 10)).extracting(row -> row.header().seq()).endsWith(2L, 9L);
        }
    }

    @Test
    void aStoredHeldStateBecomesTheLastStoredOne() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, Fixture.fading(20, "a", "c1"));
            fixture.advance(Duration.ofSeconds(1));
            fixture.state(store, Fixture.SONOS, 2, LOUNGE, Fixture.fading(21, "a", "c1"));

            store.paused(Fixture.SONOS);

            assertThat(fixture.query("SELECT seq FROM event WHERE id = (SELECT event_id FROM latest)"))
                .isEqualTo("2");
        }
    }

    @Test
    void aDisconnectLeavesAHeldStateHeldAndShowsInTheStreams() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, Fixture.fading(20, "a", "c1"));
            fixture.advance(Duration.ofSeconds(1));
            fixture.state(store, Fixture.SONOS, 2, LOUNGE, Fixture.fading(21, "a", "c1"));
            assertThat(store.streams()).extracting(Followed::connected).isEqualTo(List.of(true));

            store.disconnected(Fixture.SONOS);

            assertThat(fixture.query("SELECT count(*) FROM held")).isEqualTo("1");
            assertThat(store.streams()).extracting(Followed::connected).isEqualTo(List.of(false));
        }
    }

    @Test
    void aRampWithoutACommandThinsNoVolume() throws Exception {
        Fixture fixture = new Fixture(folder);
        String ramp = "{\"state\":\"running\"}";
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE,
                Fixture.state("{\"volume\":20}", ramp));
            fixture.advance(Duration.ofSeconds(1));

            fixture.state(store, Fixture.SONOS, 2, LOUNGE, Fixture.state("{\"volume\":21}", ramp));

            assertThat(fixture.query("SELECT count(*) FROM held")).isEqualTo("0");
        }
    }

    @Test
    void theVolumeOfOneRampIsNotThinnedIntoTheNext() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, Fixture.fading(20, "a", "c1"));
            fixture.advance(Duration.ofSeconds(1));

            fixture.state(store, Fixture.SONOS, 2, LOUNGE, Fixture.fading(21, "a", "c2"));

            assertThat(fixture.query("SELECT count(*) FROM held")).isEqualTo("0");
        }
    }

    @Test
    void aLevelThatMovedUnseenDuringARampIsStoredNotHeld() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, Fixture.fading(20, "a", "c1"));
            fixture.advance(Duration.ofSeconds(1));
            store.unreadable(Fixture.SONOS);

            fixture.state(store, Fixture.SONOS, 3, LOUNGE, Fixture.fading(21, "a", "c1"));

            assertThat(fixture.query("SELECT count(*) FROM held")).isEqualTo("0");
            assertThat(fixture.query(LAST)).isEqualTo("live " + FOUND_AT_EIGHT);
        }
    }

    @Test
    void aFindThatTheLastStoredStateAlreadyShowsIsStoredAllTheSame() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture, volume(20))) {
            // a second find at one position: known from here on, and no second row can say it
            snapshot(fixture, store, 1, volume(30));

            snapshot(fixture, store, 5, volume(20));

            assertThat(fixture.query(ROWS)).isEqualTo("3");
            assertThat(fixture.query(LAST)).startsWith("snapshot {\"volume\":");
        }
    }
}
