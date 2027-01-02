package org.gregochr.home.history.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * One rule for live: only if the report of the resource directly before, in the same unbroken stream, said the
 * member. Anything else is found, unsure since the stream was last heard before the chain first broke.
 */
class ChainTest {

    private static final String LOUNGE = "rooms/lounge";
    private static final String LAST = "SELECT origin || ' ' || coalesce(found, '-') "
        + "FROM event ORDER BY id DESC LIMIT 1";
    private static final String CHAIN = "SELECT coalesce(silent, '-') || ' ' || coalesce(broke, '-') FROM latest";
    private static final String TEN_PAST = "2027-01-10T08:00:10.000Z";

    @TempDir
    Path folder;

    /** With the clock stepped back the moment is ahead of the row's own time, so it cannot be ordered. */
    private static String volumeSince(String origin, Between between) {
        return origin + " {\"volume\":" + (between == Between.CLOCK_BACK ? "null" : "\"" + TEN_PAST + "\"") + "}";
    }

    /** What happens between the break and what is said next: neither may move when the old value last held. */
    enum Between {
        NOTHING, RESTART, CLOCK_BACK
    }

    private static String volume(int volume) {
        return Fixture.state("{\"online\":true,\"volume\":" + volume + "}", "null");
    }

    private static String unread() {
        return Fixture.state("{\"online\":true,\"unknown\":[\"volume\"]}", "null");
    }

    private final class Run implements AutoCloseable {
        private final Fixture fixture = new Fixture(folder);
        private HistoryStore store = fixture.opened();

        /** Volume 20 at 08:00:00, and the stream last heard at 08:00:10. */
        private Run() throws StoreException {
            snapshot(Fixture.EPOCH, 1, volume(20));
            fixture.advance(Duration.ofSeconds(10));
            store.heartbeat(Fixture.SONOS, fixture.clock.instant());
        }

        private void snapshot(String epoch, long seq, String state) throws StoreException {
            if (state == null) {
                fixture.snapshot(store, Fixture.SONOS, epoch, seq);
            } else {
                fixture.snapshot(store, Fixture.SONOS, epoch, seq, LOUNGE, state);
            }
        }

        private void event(long seq, String state) throws StoreException {
            fixture.state(store, Fixture.SONOS, seq, LOUNGE, state);
        }

        private void after(Duration amount, Between between) throws StoreException {
            fixture.advance(amount);
            if (between == Between.RESTART) {
                store.close();
                store = fixture.opened();
            } else if (between == Between.CLOCK_BACK) {
                fixture.clock.jumpTo(Fixture.START.minus(Duration.ofHours(1)));
            }
        }

        private String last() throws SQLException {
            return fixture.query(LAST);
        }

        @Override
        public void close() {
            store.close();
        }
    }

    /** Said empty, after a chain that broke before the member was ever known. */
    @Test
    void whatWasNeverKnownAndIsThenSaidEmptyIsDatedFromThere() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, unread());
            fixture.state(store, Fixture.SONOS, 2, LOUNGE, "[1]");
            fixture.advance(Duration.ofSeconds(10));
            fixture.state(store, Fixture.SONOS, 3, LOUNGE, Fixture.state("{\"online\":true}", "null"));
            fixture.advance(Duration.ofMinutes(10));
            fixture.state(store, Fixture.SONOS, 4, LOUNGE, unread());
            fixture.state(store, Fixture.SONOS, 5, LOUNGE, volume(30));

            assertThat(fixture.query(LAST)).isEqualTo("live {\"volume\":\"" + TEN_PAST + "\"}");
        }
    }

    @ParameterizedTest
    @EnumSource(Between.class)
    void aGapThenNotReadThenAValueIsFoundSinceBeforeTheGap(Between between) throws Exception {
        try (Run run = new Run()) {
            run.after(Duration.ofSeconds(290), Between.NOTHING);
            run.snapshot(Fixture.EPOCH, 29, unread());
            run.after(Duration.ofSeconds(3), between);
            run.event(30, volume(30));

            assertThat(run.last()).isEqualTo(volumeSince("live", between));
        }
    }

    @ParameterizedTest
    @EnumSource(Between.class)
    void theSameEndingInASnapshotIsFoundSinceBeforeTheGap(Between between) throws Exception {
        try (Run run = new Run()) {
            run.after(Duration.ofSeconds(290), Between.NOTHING);
            run.snapshot(Fixture.EPOCH, 29, unread());
            run.after(Duration.ofSeconds(3), between);
            run.snapshot(Fixture.EPOCH, 30, volume(30));

            assertThat(run.last()).isEqualTo(volumeSince("snapshot", between));
        }
    }

    @ParameterizedTest
    @EnumSource(Between.class)
    void theSameValueAfterAllThatIsNothingFound(Between between) throws Exception {
        try (Run run = new Run()) {
            run.after(Duration.ofSeconds(290), Between.NOTHING);
            run.snapshot(Fixture.EPOCH, 29, unread());
            run.after(Duration.ofSeconds(3), between);
            run.event(30, volume(20));

            assertThat(run.last()).isEqualTo("live -");
        }
    }

    @ParameterizedTest
    @EnumSource(Between.class)
    void tenMinutesUnknownWithoutAGapThenAnotherValueIsFound(Between between) throws Exception {
        try (Run run = new Run()) {
            run.event(2, unread());
            run.after(Duration.ofMinutes(10), between);
            run.event(3, volume(30));

            assertThat(run.last()).isEqualTo(volumeSince("live", between));
            run.event(4, volume(31));
            assertThat(run.last()).as("said by the report before").isEqualTo("live -");
        }
    }

    @ParameterizedTest
    @EnumSource(Between.class)
    void aLaterGapAndANewRunDoNotMoveWhenItLastHeld(Between between) throws Exception {
        try (Run run = new Run()) {
            run.after(Duration.ofSeconds(50), Between.NOTHING);
            run.event(2, unread());
            run.after(Duration.ofHours(1), Between.NOTHING);
            run.store.heartbeat(Fixture.SONOS, run.fixture.clock.instant());
            run.store.disconnected(Fixture.SONOS);
            run.after(Duration.ofMinutes(5), between);
            run.snapshot("epoch-two", 1, volume(30));

            assertThat(run.last()).isEqualTo(volumeSince("snapshot", between));
        }
    }

    @ParameterizedTest
    @EnumSource(Between.class)
    void aSnapshotWithoutTheResourceBreaksItsChain(Between between) throws Exception {
        try (Run run = new Run()) {
            run.after(Duration.ofMinutes(5), Between.NOTHING);
            run.snapshot(Fixture.EPOCH, 29, null);
            assertThat(run.fixture.query(CHAIN)).isEqualTo("- " + TEN_PAST);
            run.after(Duration.ofSeconds(3), between);
            run.event(30, volume(30));

            assertThat(run.last()).isEqualTo(volumeSince("live", between));
        }
    }

    @ParameterizedTest
    @EnumSource(Between.class)
    void aSnapshotWithTheResourceUnreadableBreaksItsChain(Between between) throws Exception {
        try (Run run = new Run()) {
            run.after(Duration.ofMinutes(5), Between.NOTHING);
            run.snapshot(Fixture.EPOCH, 29, "[1]");
            assertThat(run.fixture.query(CHAIN)).isEqualTo("- " + TEN_PAST);
            run.after(Duration.ofSeconds(3), between);
            run.event(30, volume(30));

            assertThat(run.last()).isEqualTo(volumeSince("live", between));
        }
    }

    /** At the saved position there is no gap: the missing resource breaks its own chain. */
    @ParameterizedTest
    @EnumSource(Between.class)
    void aSnapshotWithoutTheResourceAndWithoutAGapBreaksItsChain(Between between) throws Exception {
        try (Run run = new Run()) {
            run.after(Duration.ofMinutes(5), Between.NOTHING);
            run.snapshot(Fixture.EPOCH, 1, null);
            assertThat(run.fixture.query(CHAIN)).isEqualTo("- " + TEN_PAST);
            run.after(Duration.ofSeconds(3), between);
            run.event(2, volume(30));

            assertThat(run.last()).isEqualTo(volumeSince("live", between));
        }
    }

    @ParameterizedTest
    @EnumSource(Between.class)
    void anUnreadableStateEventBreaksTheChain(Between between) throws Exception {
        try (Run run = new Run()) {
            run.event(2, "[1]");
            run.after(Duration.ofMinutes(10), between);
            run.event(3, volume(30));

            assertThat(run.last()).isEqualTo(volumeSince("live", between));
        }
    }

    @ParameterizedTest
    @EnumSource(Between.class)
    void anUnknownThatCannotBeReadSaysNothingAndClearsNothing(Between between) throws Exception {
        try (Run run = new Run()) {
            run.event(2, Fixture.state("{\"unknown\":\"volume\",\"volume\":99}", "null"));
            assertThat(run.fixture.query("SELECT json_extract(reported, '$.volume') FROM latest")).isEqualTo("20");
            run.after(Duration.ofMinutes(10), between);
            run.event(3, volume(30));

            assertThat(run.last()).isEqualTo(volumeSince("live", between));
        }
    }

    /** A member never known has no moment, whatever another found in the same row has. */
    @Test
    void eachMemberFoundHasItsOwnMoment() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, unread());
            fixture.advance(Duration.ofSeconds(10));
            store.heartbeat(Fixture.SONOS, fixture.clock.instant());
            fixture.advance(Duration.ofSeconds(290));
            fixture.snapshot(store, Fixture.SONOS, "epoch-two", 1, LOUNGE,
                Fixture.state("{\"online\":false,\"volume\":30}", "null"));

            assertThat(fixture.query(LAST)).isEqualTo("snapshot {\"online\":\"" + TEN_PAST + "\",\"volume\":null}");
        }
    }

    @Test
    void aMomentFromAClockThatWasAheadIsNotSaidAndTheOthersInTheRowAre() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE,
                Fixture.state("{\"a\":1,\"b\":1}", "null"));
            fixture.clock.jumpTo(Fixture.START.minus(Duration.ofHours(1)));
            fixture.advance(Duration.ofSeconds(1));
            fixture.state(store, Fixture.SONOS, 2, LOUNGE,
                Fixture.state("{\"b\":1,\"unknown\":[\"a\"]}", "null"));
            fixture.advance(Duration.ofSeconds(599));
            store.heartbeat(Fixture.SONOS, fixture.clock.instant());
            store.disconnected(Fixture.SONOS);
            fixture.advance(Duration.ofMinutes(10));
            fixture.snapshot(store, Fixture.SONOS, "epoch-two", 1, LOUNGE,
                Fixture.state("{\"a\":2,\"b\":2}", "null"));

            assertThat(store.events(0, 10)).last().extracting(StoredEvent::found)
                .isEqualTo("{\"a\":null,\"b\":\"2027-01-10T07:10:00.000Z\"}");
        }
    }
}
