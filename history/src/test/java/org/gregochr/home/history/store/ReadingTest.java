package org.gregochr.home.history.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.util.List;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A file nobody has opened for writing is looked at before it is read, whether {@code open()} was never called or
 * stopped at the free-space floor.
 */
class ReadingTest {

    private static final String LOUNGE = "rooms/lounge";

    @TempDir
    Path folder;

    private Fixture written() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, Fixture.room(20, "a"));
        }
        return fixture;
    }

    private static HistoryStore unopened(Fixture fixture, boolean tried) {
        HistoryStore store = fixture.store();
        if (tried) {
            fixture.free.set(0);
            assertThatThrownBy(store::open).isInstanceOf(StoreException.class);
        }
        return store;
    }

    private static List<ThrowingCallable> readings(HistoryStore store) {
        return List.of(() -> store.events(0, 10), store::gaps, store::streams, () -> store.followed(Fixture.SONOS));
    }

    private void refusesEveryReading(boolean tried, Trouble trouble, String change) throws Exception {
        Fixture fixture = written();
        fixture.execute(change.split(";"));
        for (int reading = 0; reading < 4; reading++) {
            // a store each, as the first refusal is remembered
            try (HistoryStore store = unopened(fixture, tried)) {
                ThrowingCallable call = readings(store).get(reading);

                assertThatThrownBy(call).as("reading %s", reading).isInstanceOfSatisfying(StoreException.class,
                    failure -> assertThat(failure.trouble()).isEqualTo(trouble));
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aNewerSchemaIsNotRead(boolean tried) throws Exception {
        refusesEveryReading(tried, Trouble.SCHEMA_NEWER,
            "PRAGMA user_version = 2;UPDATE schema_meta SET oldest_writer = 2");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void anotherProgramsDatabaseWithTablesOfTheSameNamesIsNotRead(boolean tried) throws Exception {
        refusesEveryReading(tried, Trouble.BAD_FILE, "PRAGMA application_id = 7");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void ourOwnFileIsRead(boolean tried) throws Exception {
        try (HistoryStore store = unopened(written(), tried)) {
            assertThat(store.events(0, 10)).hasSize(1);
            assertThat(store.gaps()).hasSize(1);
            assertThat(store.streams()).hasSize(1);
            assertThat(store.followed(Fixture.SONOS)).isPresent();
        }
    }

    @Test
    void whatAReadFindsIsNotWrittenToEither() throws Exception {
        Fixture fixture = written();
        fixture.execute("PRAGMA application_id = 7");
        try (HistoryStore store = fixture.store()) {
            assertThatThrownBy(() -> store.events(0, 10)).isInstanceOf(StoreException.class);

            assertThatThrownBy(store::open).isInstanceOfSatisfying(StoreException.class,
                failure -> assertThat(failure.trouble()).isEqualTo(Trouble.BAD_FILE));
        }
    }

    @Test
    void aFileAReadFoundToBeAnothersIsNotAskedAgain() throws Exception {
        Fixture fixture = written();
        fixture.execute("PRAGMA application_id = 7");
        try (HistoryStore store = fixture.store()) {
            assertThatThrownBy(() -> store.events(0, 10)).isInstanceOf(StoreException.class);
            fixture.execute("PRAGMA application_id = " + Schema.APPLICATION_ID);

            assertThatThrownBy(() -> store.events(0, 10)).isInstanceOf(StoreException.class);
        }
    }
}
