package org.gregochr.home.history.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A service restarts and reports each resource a piece at a time: unread is not a change. */
class RestartTest {

    private static final String LOUNGE = "rooms/lounge";
    private static final String TWO = "epoch-two";
    private static final String ROWS = "SELECT seq || ' ' || origin || ' ' || coalesce(found, '-') "
        + "FROM event WHERE resource = 'rooms/lounge' ORDER BY id";
    private static final String BEFORE_THE_RESTART = "1 snapshot {\"id\":null,\"online\":null,"
        + "\"apiDisabled\":null,\"coordinator\":null,\"members\":null,\"playback\":null,\"volume\":null,"
        + "\"muted\":null,\"fixedVolume\":null,\"track\":null,\"source\":null}";
    private static final String HEARD = "2027-01-10T08:00:10.000Z";

    @TempDir
    Path folder;

    /** What RoomState serialises: every field, with null for what has not been read, and those names. */
    private static String sonos(String playback, String volume, String track, String source) {
        List<String> unknown = new ArrayList<>();
        if (playback.equals("null")) {
            unknown.addAll(List.of("\"playback\"", "\"source\"", "\"track\""));
        }
        if (volume.equals("null")) {
            unknown.addAll(List.of("\"fixedVolume\"", "\"muted\"", "\"volume\""));
        }
        String flag = volume.equals("null") ? "null" : "false";
        return Fixture.state("{\"id\":\"R1\",\"online\":true,\"apiDisabled\":false,\"coordinator\":\"lounge\","
            + "\"members\":[\"lounge\"],\"playback\":" + playback + ",\"volume\":" + volume + ",\"muted\":" + flag
            + ",\"fixedVolume\":" + flag + ",\"track\":" + track + ",\"source\":" + source
            + ",\"favourite\":null,\"item\":null,\"streamTitle\":null,\"art\":null"
            + (unknown.isEmpty() ? "" : ",\"unknown\":" + unknown.stream().sorted().toList()) + "}", "null");
    }

    private static String playing(String volume) {
        return sonos("\"playing\"", volume, "{\"title\":\"Invented Song\",\"artist\":null}", "\"queue\"");
    }

    private static void send(Fixture fixture, HistoryStore store, long seq, String data) throws StoreException {
        fixture.advance(Duration.ofSeconds(1));
        store.event(fixture.header(Fixture.SONOS, "state", TWO, seq, LOUNGE), data);
    }

    /** CommandQueues.register, RoomStates.refresh with PlayerParts.EMPTY, then FullReads' two answers. */
    private static void restarted(Fixture fixture, HistoryStore store, String volume) throws StoreException {
        fixture.snapshot(store, Fixture.SONOS, TWO, 1, LOUNGE, Fixture.state("null", "null"));
        send(fixture, store, 2, sonos("null", "null", "null", "null"));
        send(fixture, store, 3, sonos("\"playing\"", "null",
            "{\"title\":\"Invented Song\",\"artist\":null}", "\"queue\""));
        send(fixture, store, 4, playing(volume));
    }

    private static HistoryStore running(Fixture fixture) throws StoreException {
        HistoryStore store = fixture.opened();
        fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, playing("20"));
        fixture.advance(Duration.ofSeconds(10));
        store.heartbeat(Fixture.SONOS, fixture.clock.instant());
        store.disconnected(Fixture.SONOS);
        fixture.advance(Duration.ofMinutes(5));
        return store;
    }

    @Test
    void nothingChangedInTheGapSoNothingIsFoundAndNothingWentToNull() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = running(fixture)) {
            restarted(fixture, store, "20");

            assertThat(fixture.query(ROWS))
                .isEqualTo(BEFORE_THE_RESTART + ",1 snapshot -,2 live -,3 live -,4 live -");
        }
    }

    @Test
    void aChangeInTheGapIsFoundByTheReportThatFirstReadsIt() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = running(fixture)) {
            restarted(fixture, store, "30");
            send(fixture, store, 5, playing("31"));
            send(fixture, store, 6, sonos("\"playing\"", "31", "null", "\"queue\""));

            assertThat(fixture.query(ROWS)).isEqualTo(BEFORE_THE_RESTART
                + ",1 snapshot -,2 live -,3 live -,4 live {\"volume\":\"" + HEARD + "\"}" + ",5 live -,6 live -");
            assertThat(fixture.query("SELECT json_extract(reported, '$.volume') || ' ' "
                + "|| coalesce(json_extract(reported, '$.track'), 'cleared') FROM latest")).isEqualTo("31 cleared");
        }
    }

    /** hue-service's group: whole from the start, but not online until its stream has caught up. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aLightsGroupAfterItsServiceRestarted(boolean switchedOff) throws Exception {
        Fixture fixture = new Fixture(folder);
        String after = switchedOff ? "false" : "true";
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, group(true, "true"));
            fixture.advance(Duration.ofSeconds(10));
            store.heartbeat(Fixture.SONOS, fixture.clock.instant());
            fixture.advance(Duration.ofMinutes(5));
            fixture.snapshot(store, Fixture.SONOS, TWO, 1, LOUNGE, Fixture.state("null", "null"));
            send(fixture, store, 2, group(false, after));
            send(fixture, store, 3, group(true, after));

            String since = "\":\"" + HEARD + "\"";
            String second = "{\"online" + since + (switchedOff ? ",\"on" + since : "") + "}";
            assertThat(fixture.query(ROWS)).isEqualTo(
                "1 snapshot {\"id\":null,\"online\":null,\"on\":null,\"brightness\":null,\"mirek\":null}"
                    + ",1 snapshot -,2 live " + second + ",3 live -");
        }
    }

    private static String group(boolean online, String on) {
        return Fixture.state("{\"id\":\"G1\",\"online\":" + online + ",\"on\":" + on
            + ",\"brightness\":40.0,\"mirek\":300,\"activeScene\":null,\"snapshotAt\":null}", "null");
    }

    @Test
    void aSnapshotIsStoredWhenTheLastRowDoesNotShowWhatIsKnownNow() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = running(fixture)) {
            fixture.snapshot(store, Fixture.SONOS, TWO, 1, LOUNGE, Fixture.state("null", "null"));
            send(fixture, store, 2, sonos("null", "null", "null", "null"));
            fixture.advance(Duration.ofMinutes(1));
            fixture.snapshot(store, Fixture.SONOS, TWO, 40, LOUNGE, playing("20"));
            fixture.advance(Duration.ofMinutes(1));
            fixture.snapshot(store, Fixture.SONOS, TWO, 80, LOUNGE, playing("20"));

            assertThat(fixture.query(ROWS))
                .isEqualTo(BEFORE_THE_RESTART + ",1 snapshot -,2 live -,40 snapshot -");
        }
    }

    @Test
    void aMissingMemberAndANullOneAreTheSameAtEveryDepth() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, Fixture.state(
                "{\"track\":{\"title\":\"a\",\"album\":null},\"members\":[{\"x\":null}],\"item\":null}", "null"));
            fixture.snapshot(store, Fixture.SONOS, TWO, 1, LOUNGE,
                Fixture.state("{\"track\":{\"title\":\"a\"},\"members\":[{}]}", "null"));

            assertThat(fixture.query("SELECT coalesce(found, '-') FROM event ORDER BY id"))
                .isEqualTo("{\"track\":null,\"members\":null},-");
        }
    }

    @Test
    void anEventProvesTheStreamOnlyUpToItsOwnTime() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, playing("20"));
            fixture.advance(Duration.ofHours(1));
            Instant then = Fixture.START.plus(Duration.ofMinutes(5));
            store.event(new EventHeader(Fixture.SONOS, "state", Fixture.EPOCH, 2, then, LOUNGE, "epoch-one-2"),
                playing("21"));
            store.disconnected(Fixture.SONOS);
            fixture.advance(Duration.ofMinutes(1));
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 90, LOUNGE, playing("40"));

            assertThat(store.gaps()).last().satisfies(gap -> assertThat(gap.from())
                .isEqualTo("2027-01-10T08:05:00.000Z"));
            assertThat(store.events(0, 10)).last().satisfies(row -> assertThat(row.found())
                .contains("\"2027-01-10T08:05:00.000Z\""));
        }
    }

    @Test
    void aClockThatStepsBackDoesNotStretchTheGapToTheOldTime() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1);
            fixture.clock.jumpTo(Fixture.START.minus(Duration.ofHours(1)));
            store.heartbeat(Fixture.SONOS, fixture.clock.instant());
            fixture.advance(Duration.ofMinutes(10));
            store.heartbeat(Fixture.SONOS, fixture.clock.instant());
            store.disconnected(Fixture.SONOS);
            fixture.advance(Duration.ofMinutes(10));
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 90);

            assertThat(store.gaps()).last().isEqualTo(new Gap("sonos", "2027-01-10T07:10:00.000Z",
                "2027-01-10T07:20:00.000Z", "too-far-behind",
                "2027-01-10T07:20:00.000Z"));
        }
    }

    @Test
    void nullDataIsRefused() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1);
            EventHeader header = fixture.header(Fixture.SONOS, "occurrence", Fixture.EPOCH, 2, LOUNGE);

            assertThatThrownBy(() -> store.event(header, null)).isInstanceOf(NullPointerException.class);
            assertThat(store.followed(Fixture.SONOS)).map(Followed::seq).contains(1L);
        }
    }

    @Test
    void noTypeThatCarriesAResourceOrDataSaysItInToString() throws SQLException {
        EventHeader header = new EventHeader("sonos", "state", "e", 1, Fixture.START, "rooms/secret", "e-1");

        assertThat(header.toString()).doesNotContain("secret").contains("sonos");
        assertThat(new StoredEvent(1, header, "t", "live", null, 0, 0, "secret data").toString())
            .doesNotContain("secret");
        assertThat(new Writer.Stored("secret data", "t").toString()).doesNotContain("secret");
        assertThat(new Writer.Held(header, "t", 0, 0, "secret data").toString()).doesNotContain("secret");
        assertThat(new Recorder.Report(header, "secret data", StateJson.object(null), 0).toString())
            .doesNotContain("secret");
        assertThat(new Writer.Latest(1, "secret", "[\"secret\"]", "{}", null, "e", false).toString())
            .doesNotContain("secret");
    }
}
