package org.gregochr.home.history.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * What a kill at each boundary of the set-up leaves, taken from a real child JVM: see {@link KilledSetup}. One child
 * waits at every boundary while its files are copied, and two more are really halted, to show that a copy is what a
 * kill leaves. Not part of the PIT run, as a child never sees a mutant.
 */
class KilledSetupTest {

    /** Six tables, four indexes and the view. */
    private static final String WHOLE = "11";
    /** The boundaries of the set-up as it is; a new step or statement changes it. */
    private static final int BOUNDARIES = 34;
    /** The last boundary at which the schema is not yet committed. */
    private static final int BEFORE_THE_COMMIT = 27;
    private static final List<String> FILES = List.of("", "-wal", "-shm", "-journal");

    @TempDir
    Path folder;

    @Test
    void whatIsOnTheDiskAtAnyBoundaryOfTheSetUpOpensWhole() throws Exception {
        Path home = Files.createDirectory(folder.resolve("child"));
        Path database = new Fixture(home).file;
        Process child = child(home, database, KilledSetup.WAIT);
        List<Path> left = new ArrayList<>();
        StringBuilder said = new StringBuilder();
        try (BufferedReader out = child.inputReader(StandardCharsets.UTF_8);
                BufferedWriter in = child.outputWriter(StandardCharsets.UTF_8)) {
            for (String line = out.readLine(); line != null; line = out.readLine()) {
                said.append(line).append('\n');
                if (line.startsWith(KilledSetup.AT)) {
                    left.add(copy(database, Files.createDirectory(folder.resolve("at-" + (left.size() + 1)))));
                    in.write("go\n");
                    in.flush();
                }
            }
        }
        assertThat(child.waitFor()).as("%s", said).isZero();
        assertThat(said.toString()).contains(KilledSetup.DONE);
        assertThat(left).hasSize(BOUNDARIES);
        for (Path copy : left) {
            assertOpensWhole(copy);
        }
    }

    /** While the pragmas are set, and just before the schema is committed. */
    @ParameterizedTest
    @ValueSource(ints = {8, BEFORE_THE_COMMIT})
    void aProcessReallyHaltedLeavesAFileThatOpensWhole(int boundary) throws Exception {
        Path home = Files.createDirectory(folder.resolve("halted"));
        Fixture fixture = new Fixture(home);
        Process child = child(home, fixture.file, String.valueOf(boundary));
        String said = new String(child.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(child.waitFor()).as("%s", said).isEqualTo(KilledSetup.HALTED);
        // looked at plainly before the store does: the halt fell before the schema was committed
        assertThat(fixture.query("PRAGMA user_version")).isEqualTo("0");
        assertThat(fixture.query("SELECT count(*) FROM sqlite_master")).isEqualTo("0");

        assertOpensWhole(fixture.file);
    }

    private static Process child(Path home, Path database, String what) throws IOException {
        return new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-XX:TieredStopAtLevel=1", "-XX:+UseSerialGC", "-Dorg.sqlite.tmpdir=" + home, "-cp",
                System.getProperty("java.class.path"), KilledSetup.class.getName(), database.toString(), what)
            .redirectErrorStream(true).start();
    }

    private static Path copy(Path database, Path into) throws IOException {
        for (String suffix : FILES) {
            Path file = database.resolveSibling(database.getFileName() + suffix);
            if (Files.exists(file)) {
                Files.copy(file, into.resolve(file.getFileName()));
            }
        }
        return into.resolve(database.getFileName());
    }

    /** Opens what was left as the next run would. */
    private static void assertOpensWhole(Path database) throws StoreException, SQLException {
        Fixture fixture = new Fixture(database.getParent());
        try (HistoryStore store = fixture.opened()) {
            assertThat(fixture.query("SELECT count(*) FROM sqlite_master WHERE type IN ('table', 'view', 'index') "
                + "AND name NOT LIKE 'sqlite_%'")).as("%s", database).isEqualTo(WHOLE);
            assertThat(fixture.query("PRAGMA user_version")).isEqualTo("1");
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, "rooms/lounge", Fixture.room(5, "a"));
            assertThat(store.events(0, 10)).hasSize(1);
        }
    }
}
