package org.gregochr.home.history.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Duration;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Killed between any two steps of a write: each event once, and none lost. */
class KilledWriteTest {

    @TempDir
    Path folder;

    private Outcome redelivered;

    /** What the follower does with one delivery, given a store after a restart. */
    @FunctionalInterface
    private interface Delivery {
        void to(HistoryStore store, Fixture fixture) throws StoreException;
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void anEventThatEndsARampIsStoredOnceWithTheHeldOneWhereverTheProcessDies(boolean after) throws Exception {
        killedAtEveryStep(after, (store, fixture) -> fixture.state(store, Fixture.SONOS, 5, "rooms/lounge",
            Fixture.room(9, "Invented Song")));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aHeldBackStateIsHeldOnceWhereverTheProcessDies(boolean after) throws Exception {
        killedAtEveryStep(after, (store, fixture) -> fixture.state(store, Fixture.SONOS, 5, "rooms/lounge",
            Fixture.fading(9, "Invented Song", "ramp-1")));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aSnapshotAndItsGapAreStoredOnceWhereverTheProcessDies(boolean after) throws Exception {
        killedAtEveryStep(after, (store, fixture) -> fixture.snapshot(store, Fixture.SONOS, "epoch-two", 3,
            "rooms/lounge", Fixture.room(40, "Another Song"), "rooms/study", Fixture.room(1, "Quiet")));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aKillWhileTheSchemaIsMadeLeavesAFileThatCanStillBeMade(boolean after) throws Exception {
        for (int at = 1;; at++) {
            Fixture fixture = new Fixture(Files.createTempDirectory(folder, "schema"));
            FailingConnections failing = new FailingConnections(at, after);
            fixture.opener = failing;
            try (HistoryStore store = fixture.store()) {
                store.open();
            } catch (StoreException e) {
                assertThat(e.trouble()).isEqualTo(Trouble.CANNOT_WRITE);
            }
            fixture.opener = DriverManager::getConnection;
            try (HistoryStore store = fixture.opened()) {
                assertThat(fixture.query("PRAGMA user_version")).isEqualTo("1");
                assertThat(store.events(0, 10)).isEmpty();
            }
            if (!failing.fired()) {
                assertThat(at).isGreaterThan(5);
                return;
            }
        }
    }

    private void killedAtEveryStep(boolean after, Delivery delivery) throws Exception {
        Outcome before = inFile(prepared());
        Outcome whole = delivered(new FailingConnections(0, false), delivery);
        int steps = 0;
        for (int at = 1;; at++) {
            FailingConnections failing = new FailingConnections(at, after);
            Outcome left = delivered(failing, delivery);
            assertThat(left).as("left when killed %s step %s", after ? "after" : "before", at).isIn(before, whole);
            assertThat(redelivered).as("redelivered after step %s", at).isEqualTo(whole);
            if (!failing.fired()) {
                break;
            }
            steps++;
        }
        assertThat(steps).isGreaterThan(5);
    }

    /** What is in the file, read without changing it through the store. */
    private static Outcome inFile(Fixture fixture) throws Exception {
        assertThat(fixture.query("SELECT count(*) FROM latest WHERE event_id NOT IN (SELECT id FROM event)"))
            .isEqualTo("0");
        return new Outcome(fixture.query("SELECT resource || ' ' || origin || ' ' || seq || ' ' || thinned FROM event "
                + "ORDER BY id"),
            fixture.query("SELECT seq FROM held"),
            fixture.query("SELECT resource || ' ' || event_id || ' ' || reported || ' ' "
                + "|| coalesce(pending, '-') || ' ' || unseen FROM latest ORDER BY resource"),
            fixture.query("SELECT from_ts || ' ' || to_ts || ' ' || reason FROM gap ORDER BY id"),
            fixture.query("SELECT epoch || ' ' || seq || ' ' || last_heard FROM stream"));
    }

    /** What is in the file. */
    private record Outcome(String events, String held, String latest, String gaps, String stream) {
    }

    private Fixture prepared() throws Exception {
        Fixture fixture = new Fixture(Files.createTempDirectory(folder, "run"));
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, "rooms/lounge",
                Fixture.room(40, "Invented Song"));
            fixture.advance(Duration.ofSeconds(1));
            fixture.state(store, Fixture.SONOS, 2, "rooms/lounge", Fixture.fading(12, "Invented Song", "ramp-1"));
            fixture.advance(Duration.ofSeconds(1));
            fixture.state(store, Fixture.SONOS, 3, "rooms/lounge", Fixture.fading(11, "Invented Song", "ramp-1"));
        }
        // the close above stored the held one: hold another, in a run that is not closed
        HistoryStore dying = fixture.store();
        fixture.advance(Duration.ofSeconds(1));
        fixture.state(dying, Fixture.SONOS, 4, "rooms/lounge", Fixture.fading(10, "Invented Song", "ramp-1"));
        fixture.advance(Duration.ofSeconds(1));
        return fixture;
    }

    /** The file after the delivery, or after as much of it as was done before the process died. */
    private Outcome delivered(FailingConnections failing, Delivery delivery) throws Exception {
        Fixture fixture = prepared();
        HistoryStore killed = new HistoryStore(new StoreSettings(fixture.file, 0, fixture.free::get, fixture.clock,
            fixture.clock.ticker(), fixture.scheduler, failing));
        try {
            delivery.to(killed, fixture);
        } catch (StoreException e) {
            assertThat(e.trouble()).isEqualTo(Trouble.CANNOT_WRITE);
        }
        Outcome left = inFile(fixture);
        // the restart: the follower gives the same delivery again
        delivery.to(fixture.store(), fixture);
        redelivered = inFile(fixture);
        return left;
    }
}
