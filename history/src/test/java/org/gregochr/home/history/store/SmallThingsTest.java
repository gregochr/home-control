package org.gregochr.home.history.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

/** What the small parts say: nothing private in a text, what counts as the same value, and the exact edges. */
class SmallThingsTest {

    @TempDir
    Path folder;

    private static final EventHeader HEADER = new EventHeader("sonos", "state", "e", 3,
        Instant.parse("2027-01-10T08:00:00Z"), "rooms/lounge", "e-3");

    @Test
    void noTextOfARowOrReportHoldsAValue() {
        assertThat(new Writer.Latest(7, "{\"name\":\"x\"}", "[\"x\"]", "{}", "b", "e", true))
            .hasToString("Latest[eventId=7, epoch=e]");
        assertThat(new Writer.Stored("secret", "t")).hasToString("Stored[ts=t]");
        assertThat(new Writer.Held(HEADER, "r", 1, 2, "secret"))
            .hasToString("Held[header=" + HEADER + ", skipped=1, thinned=2]");
        assertThat(new StoredEvent(4, HEADER, "r", "live", "secret", 0, 0, "secret"))
            .hasToString("StoredEvent[id=4, header=" + HEADER + ", origin=live]");
        assertThat(new Recorder.Report(HEADER, "secret", StateJson.object(null), 2))
            .hasToString("Report[header=" + HEADER + ", skipped=2]");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "1 | \"1\"", "\"1\" | 1", "{} | \"x\"", "\"x\" | {}", "{} | []", "[] | \"\"", "\"\" | []", "[1] | [1,2]",
        "[1,2] | [1]", "[1,2] | [1,3]"})
    void valuesOfDifferentShapesOrLengthsAreNotTheSame(String one, String other) {
        JsonMapper mapper = JsonMapper.shared();

        assertThat(StateJson.same(mapper.readTree(one), mapper.readTree(other))).isFalse();
    }

    @Test
    void theFreeSpaceSettingsRefuseAPathThatStartsWithAQuestionMark() {
        ManualClock clock = new ManualClock(Fixture.START);

        assertThatThrownBy(() -> new StoreSettings(Path.of("?mode=ro"), 0, () -> 1, clock, clock.ticker(),
            new ManualScheduler(clock), (url, properties) -> null))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theFreeSpaceFloorIsAsConfiguredAndFiveGigabytesUnlessItIs() {
        ManualClock clock = new ManualClock(Fixture.START);
        ManualScheduler scheduler = new ManualScheduler(clock);
        Path file = folder.resolve("history.db");

        assertThat(StoreSettings.of(file, clock, clock.ticker(), scheduler).minFreeBytes())
            .isEqualTo(5L * 1024 * 1024 * 1024);
        assertThat(StoreSettings.of(file, 123, clock, clock.ticker(), scheduler).minFreeBytes()).isEqualTo(123);
        assertThat(StoreSettings.of(file, 0, clock, clock.ticker(), scheduler).minFreeBytes()).isZero();
    }

    @Test
    void aNegativeFreeSpaceFloorIsRefused() {
        ManualClock clock = new ManualClock(Fixture.START);
        ManualScheduler scheduler = new ManualScheduler(clock);

        assertThatThrownBy(() -> StoreSettings.of(folder.resolve("history.db"), -1, clock, clock.ticker(), scheduler))
            .isInstanceOf(IllegalArgumentException.class).hasMessage("The free-space floor must not be negative");
    }

    private Path header(int pageSize, int applicationId, int size) throws IOException {
        byte[] bytes = new byte[size];
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        buffer.put("SQLite format 3\0".getBytes(StandardCharsets.US_ASCII));
        buffer.putShort(16, (short) pageSize);
        buffer.putInt(68, applicationId);
        return Files.write(folder.resolve("h-" + pageSize + "-" + size), bytes);
    }

    @ParameterizedTest
    @CsvSource({"4096,0,4096,true", "4096,0,8192,false", "1,0,65536,true", "1,0,65537,false", "4096,5,4096,false"})
    void anUnmarkedFileMayBeOursOnlyIfItIsAtMostOnePage(int page, int id, int size, boolean ours)
            throws Exception {
        assertThat(Header.mayBeOurs(header(page, id, size))).isEqualTo(ours);
    }

    @Test
    void aFileCutShortInItsHeaderIsNotOurs() throws Exception {
        Path cut = Files.write(folder.resolve("cut"),
            "SQLite format 3\0 and no more".getBytes(StandardCharsets.US_ASCII));

        assertThat(Header.mayBeOurs(cut)).isFalse();
    }

    @Test
    void aFileWithTheHistorysMarkButNotSqlitesIsNotOurs() throws Exception {
        byte[] bytes = new byte[200];
        ByteBuffer.wrap(bytes).putInt(68, Schema.APPLICATION_ID);

        assertThat(Header.mayBeOurs(Files.write(folder.resolve("marked"), bytes))).isFalse();
    }
}
