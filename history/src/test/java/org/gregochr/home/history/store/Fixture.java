package org.gregochr.home.history.store;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicLong;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;

/** A store on a temporary folder with fake time, and what the tests say to it. */
final class Fixture {

    static final String SONOS = "sonos";
    static final String HUE = "hue";
    static final String EPOCH = "epoch-one";
    static final Instant START = Instant.parse("2027-01-10T08:00:00Z");

    final Path file;
    final ManualClock clock = new ManualClock(START);
    final ManualScheduler scheduler = new ManualScheduler(clock);
    final AtomicLong free = new AtomicLong(1_000_000_000L);
    ConnectionOpener opener = DriverManager::getConnection;

    Fixture(Path folder) {
        this.file = folder.resolve("history.db");
    }

    HistoryStore store() {
        return new HistoryStore(new StoreSettings(file, 1_000L, free::get, clock, clock.ticker(), scheduler,
            (url, properties) -> opener.open(url, properties)));
    }

    HistoryStore opened() throws StoreException {
        HistoryStore store = store();
        store.open();
        return store;
    }

    void advance(Duration amount) {
        clock.advance(amount);
    }

    /** A header at the clock's present time. */
    EventHeader header(String service, String type, String epoch, long seq, String resource) {
        return new EventHeader(service, type, epoch, seq, clock.instant(), resource, epoch + "-" + seq);
    }

    void state(HistoryStore store, String service, long seq, String resource, String data) throws StoreException {
        store.event(header(service, "state", EPOCH, seq, resource), data);
    }

    void snapshot(HistoryStore store, String service, String epoch, long seq, String... resourcesAndStates)
            throws StoreException {
        StringBuilder data = new StringBuilder("{\"resources\":{");
        for (int i = 0; i < resourcesAndStates.length; i += 2) {
            data.append(i == 0 ? "" : ",").append('"').append(resourcesAndStates[i]).append("\":")
                .append(resourcesAndStates[i + 1]);
        }
        store.snapshot(header(service, "snapshot", epoch, seq, null), data.append("}}").toString());
    }

    static String room(int volume, String track) {
        return state("{\"volume\":" + volume + ",\"track\":{\"title\":\"" + track + "\"}}", "null");
    }

    static String fading(int volume, String track, String command) {
        return state("{\"volume\":" + volume + ",\"track\":{\"title\":\"" + track + "\"}}",
            "{\"commandId\":\"" + command + "\",\"state\":\"running\"}");
    }

    static String state(String reported, String ramp) {
        return "{\"reported\":" + reported + ",\"desired\":null,\"pendingCommandId\":null,\"ramp\":" + ramp + "}";
    }

    /** The stored rows as short lines: resource, origin, seq, thinned. */
    static List<String> lines(HistoryStore store) throws StoreException {
        return store.events(0, 10_000).stream()
            .map(row -> row.header().resource() + " " + row.origin() + " " + row.header().seq() + " "
                + row.thinned())
            .toList();
    }

    /** One value from the file, read by itself. */
    String query(String sql) throws SQLException {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file, new Properties());
                Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery(sql)) {
            List<String> values = new ArrayList<>();
            while (rows.next()) {
                values.add(rows.getString(1));
            }
            return String.join(",", values);
        }
    }

    void execute(String... sql) throws SQLException {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file);
                Statement statement = connection.createStatement()) {
            for (String one : sql) {
                statement.execute(one);
            }
        }
    }
}
