package org.gregochr.home.history.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/** Why a stream that lost nothing itself was paused is its next gap's reason, until it shows that it lost nothing. */
class PausingTest {

    private static final String LOUNGE = "rooms/lounge";

    @TempDir
    Path folder;

    /** A connection's call the store hears of, none of which stores anything here. */
    private enum Heard {
        SNAPSHOT((fixture, store) -> fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1)),
        REPLAYED_EVENT((fixture, store) -> fixture.state(store, Fixture.SONOS, 1, LOUNGE, Fixture.room(1, "a"))),
        HEARTBEAT((fixture, store) -> store.heartbeat(Fixture.SONOS)),
        TIMED_HEARTBEAT((fixture, store) -> store.heartbeat(Fixture.SONOS, fixture.clock.instant()));

        private final Call call;

        Heard(Call call) {
            this.call = call;
        }
    }

    private interface Call {
        void of(Fixture fixture, HistoryStore store) throws StoreException;
    }

    private static HistoryStore started(Fixture fixture) throws StoreException {
        HistoryStore store = fixture.opened();
        fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1);
        return store;
    }

    /** The reason of the gap that a snapshot far ahead writes now. */
    private static String nextReason(Fixture fixture, HistoryStore store, String service) throws StoreException {
        fixture.snapshot(store, service, Fixture.EPOCH, 900);
        List<Gap> gaps = store.gaps().stream().filter(gap -> gap.service().equals(service)).toList();
        return gaps.get(gaps.size() - 1).reason();
    }

    /** One stream's write fails for a full disk, and both are paused; the other has lost nothing itself. */
    @ParameterizedTest
    @CsvSource({"DISK_LOW,disk", "CANNOT_WRITE,cannot-write"})
    void aStreamPausedByAnothersTroubleSaysItWhenItIsTooFarBehind(Trouble trouble, String reason) throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            fixture.snapshot(store, Fixture.HUE, Fixture.EPOCH, 1);
            fixture.free.set(0);
            assertThatThrownBy(() -> fixture.state(store, Fixture.SONOS, 2, LOUNGE, Fixture.room(1, "a")))
                .isInstanceOf(StoreException.class);
            store.pausing(Fixture.HUE, trouble);
            fixture.free.set(1_000);
            store.disconnected(Fixture.HUE);
            fixture.advance(Duration.ofHours(1));

            assertThat(nextReason(fixture, store, Fixture.HUE)).isEqualTo(reason);
        }
    }

    @ParameterizedTest
    @EnumSource(value = Trouble.class, names = {"BAD_FILE", "SCHEMA_NEWER", "READ_TOO_SLOW", "FAULT"})
    void aTroubleThatStopsNoWritingForAWhileNamesNoReason(Trouble trouble) throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            store.pausing(Fixture.SONOS, trouble);

            assertThat(nextReason(fixture, store, Fixture.SONOS)).isEqualTo("too-far-behind");
        }
    }

    @Test
    void aLaterPauseThatNamesNoReasonKeepsTheEarlierOne() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            store.pausing(Fixture.SONOS, Trouble.DISK_LOW);
            store.pausing(Fixture.SONOS, Trouble.FAULT);

            assertThat(nextReason(fixture, store, Fixture.SONOS)).isEqualTo("disk");
        }
    }

    /** A pause lets the event being handled finish. */
    @Test
    void anEventThatThePausedConnectionStillCommitsLeavesIt() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            store.pausing(Fixture.SONOS, Trouble.DISK_LOW);
            fixture.state(store, Fixture.SONOS, 2, LOUNGE, Fixture.room(1, "a"));
            store.disconnected(Fixture.SONOS);

            assertThat(nextReason(fixture, store, Fixture.SONOS)).isEqualTo("disk");
        }
    }

    @Test
    void aCommittedEventOfALaterConnectionClearsIt() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            store.pausing(Fixture.SONOS, Trouble.DISK_LOW);
            store.disconnected(Fixture.SONOS);
            fixture.state(store, Fixture.SONOS, 2, LOUNGE, Fixture.room(1, "a"));

            assertThat(nextReason(fixture, store, Fixture.SONOS)).isEqualTo("too-far-behind");
        }
    }

    @Test
    void theSnapshotWhoseGapItNamesClearsIt() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            store.pausing(Fixture.SONOS, Trouble.DISK_LOW);
            store.disconnected(Fixture.SONOS);
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 40);

            assertThat(store.gaps()).last().extracting(Gap::reason).isEqualTo("disk");
            assertThat(nextReason(fixture, store, Fixture.SONOS)).isEqualTo("too-far-behind");
        }
    }

    /** The pause has not yet ended the connection: its heartbeat shows nothing of what follows the resume. */
    @ParameterizedTest
    @EnumSource(Heard.class)
    void aHeartbeatOfTheConnectionThatWasPausedLeavesIt(Heard heard) throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            store.disconnected(Fixture.SONOS);
            heard.call.of(fixture, store);
            store.pausing(Fixture.SONOS, Trouble.DISK_LOW);
            store.heartbeat(Fixture.SONOS, fixture.clock.instant());
            store.disconnected(Fixture.SONOS);

            assertThat(nextReason(fixture, store, Fixture.SONOS)).isEqualTo("disk");
        }
    }

    /** Within the minute of the last save, so it is the disconnect that makes the heartbeat one that is saved. */
    @Test
    void aHeartbeatOfTheNextConnectionClearsIt() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            store.pausing(Fixture.SONOS, Trouble.DISK_LOW);
            store.heartbeat(Fixture.SONOS);
            store.disconnected(Fixture.SONOS);
            store.heartbeat(Fixture.SONOS);

            assertThat(nextReason(fixture, store, Fixture.SONOS)).isEqualTo("too-far-behind");
        }
    }

    @Test
    void aHeartbeatAfterAPauseThatMetNoConnectionClearsIt() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            store.disconnected(Fixture.SONOS);
            store.pausing(Fixture.SONOS, Trouble.DISK_LOW);
            store.heartbeat(Fixture.SONOS);

            assertThat(nextReason(fixture, store, Fixture.SONOS)).isEqualTo("too-far-behind");
        }
    }

    @Test
    void aHeartbeatThatCannotBeSavedLeavesIt() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            store.disconnected(Fixture.SONOS);
            store.pausing(Fixture.SONOS, Trouble.DISK_LOW);
            fixture.free.set(0);
            assertThatThrownBy(() -> store.heartbeat(Fixture.SONOS)).isInstanceOf(StoreException.class);
            fixture.free.set(1_000);

            assertThat(nextReason(fixture, store, Fixture.SONOS)).isEqualTo("disk");
        }
    }

    @Test
    void aTroubleMetInAHeartbeatIsSaidOnceTheFollowerTellsOfThePause() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            fixture.advance(Duration.ofMinutes(2));
            fixture.free.set(0);
            assertThatThrownBy(() -> store.heartbeat(Fixture.SONOS, fixture.clock.instant()))
                .isInstanceOf(StoreException.class);
            store.pausing(Fixture.SONOS, Trouble.DISK_LOW);
            fixture.free.set(1_000);
            store.disconnected(Fixture.SONOS);

            assertThat(nextReason(fixture, store, Fixture.SONOS)).isEqualTo("disk");
        }
    }

    @Test
    void aStreamsOwnLossComesBeforeAPause() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            store.unreadable(Fixture.SONOS);
            store.pausing(Fixture.SONOS, Trouble.DISK_LOW);

            assertThat(nextReason(fixture, store, Fixture.SONOS)).isEqualTo("unreadable-event");
        }
    }

    /** A refusal that names no reason of its own has still lost something, so no heartbeat shows otherwise. */
    @Test
    void aHeartbeatOfAServiceThatLostSomethingLeavesIt() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            assertThatThrownBy(() -> store.event(fixture.header(Fixture.SONOS, "state", "another", 2, LOUNGE), "{}"))
                .isInstanceOf(OutOfOrder.class);
            store.pausing(Fixture.SONOS, Trouble.DISK_LOW);
            store.disconnected(Fixture.SONOS);
            store.heartbeat(Fixture.SONOS);

            assertThat(nextReason(fixture, store, Fixture.SONOS)).isEqualTo("disk");
        }
    }
}
