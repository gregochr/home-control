package org.gregochr.home.history.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.stream.Stream;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Nothing a service sends may throw, and one resource that cannot be read never hides the others. */
class RubbishTest {

    private static final String LOUNGE = "rooms/lounge";
    private static final String KITCHEN = "rooms/kitchen";
    private static final String ROWS = "SELECT count(*) FROM event WHERE resource = 'rooms/";

    @TempDir
    Path folder;

    @ParameterizedTest
    @ValueSource(strings = {"null", "[1]", "{", "\"x\"", "7", "{}", "{\"reported\":5}", "{\"reported\":[]}",
        "{\"reported\":{\"unknown\":5}}", "{\"reported\":{\"unknown\":\"volume\"}}",
        "{\"reported\":{\"unknown\":{}}}", "{\"reported\":{\"unknown\":[1]}}",
        "{\"reported\":{\"unknown\":[null]}}", "{\"reported\":{},\"ramp\":5}"})
    void anyEventIsTakenAndSoIsTheSnapshotAfterIt(String rubbish) throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, Fixture.room(20, "a"));
            fixture.state(store, Fixture.SONOS, 2, LOUNGE, rubbish);
        }
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 3, LOUNGE, Fixture.room(30, "a"));

            assertThat(fixture.query(ROWS + "lounge'")).isEqualTo("3");
        }
    }

    static Stream<String> resources() {
        return Stream.of("null", "[1]", "\"x\"", "7", "{}", "{\"reported\":5}", "{\"reported\":{\"unknown\":5}}",
            "{\"reported\":{\"unknown\":[1]}}", "[".repeat(40) + "1" + "]".repeat(40));
    }

    @ParameterizedTest
    @MethodSource("resources")
    void anyResourceOfASnapshotIsTakenAndSoAreTheOthers(String rubbish) throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, Fixture.room(20, "a"));
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 2, LOUNGE, rubbish, KITCHEN,
                Fixture.room(5, "b"));
            assertThat(fixture.query(ROWS + "kitchen'")).isEqualTo("1");
        }
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 3, LOUNGE, Fixture.room(30, "a"));

            assertThat(fixture.query("SELECT found FROM event WHERE resource = 'rooms/lounge' ORDER BY id DESC "
                + "LIMIT 1")).startsWith("{\"volume\":");
        }
    }

    /** The last stored state of a resource may be one that cannot be read: it shows nothing. */
    @ParameterizedTest
    @ValueSource(strings = {"null", "[1]"})
    void aStoredStateThatCannotBeReadShowsNothingSoTheNextOneIsStored(String rubbish) throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, Fixture.room(20, "a"));
            fixture.state(store, Fixture.SONOS, 2, LOUNGE, rubbish);
        }
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 3, LOUNGE, Fixture.room(20, "a"));

            assertThat(fixture.query(ROWS + "lounge'")).isEqualTo("3");
        }
    }
}
