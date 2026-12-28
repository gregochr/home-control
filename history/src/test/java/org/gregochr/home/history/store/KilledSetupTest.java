package org.gregochr.home.history.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A process really killed at every boundary of the set-up, one child JVM each: see {@link KilledSetup}. */
class KilledSetupTest {

    /** Children at once; each has a folder of its own, so the order they run in does not matter. */
    private static final int AT_ONCE = 4;

    /** Six tables, five indexes and the view. */
    private static final String WHOLE = "12";

    @TempDir
    Path folder;

    @Test
    void aProcessKilledAtAnyBoundaryOfTheSetUpLeavesAFileThatOpensWhole() throws Exception {
        int boundaries = 0;
        try (ExecutorService pool = Executors.newFixedThreadPool(AT_ONCE)) {
            for (int from = 1; boundaries == 0; from += AT_ONCE) {
                List<Future<Boolean>> killed = new ArrayList<>();
                for (int at = from; at < from + AT_ONCE; at++) {
                    int boundary = at;
                    killed.add(pool.submit(() -> killedAt(boundary)));
                }
                boundaries = firstNotKilled(from, killed);
            }
        }
        // the open, the pragmas, the schema's statements and the commit
        assertThat(boundaries).isGreaterThan(20);
    }

    /** The first boundary there was none of, or 0 if the set-up was killed at each. */
    private static int firstNotKilled(int from, List<Future<Boolean>> killed)
            throws InterruptedException, ExecutionException {
        int first = 0;
        for (int i = 0; i < killed.size(); i++) {
            if (!killed.get(i).get() && first == 0) {
                first = from + i;
            }
        }
        return first;
    }

    /** Kills a child at the boundary, then opens what it left as the next run would. */
    private boolean killedAt(int boundary) throws IOException, InterruptedException, StoreException,
            SQLException {
        Path home = Files.createDirectory(folder.resolve("at-" + boundary));
        Fixture fixture = new Fixture(home);
        Path output = home.resolve("child.log");
        Process child = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-XX:TieredStopAtLevel=1", "-XX:+UseSerialGC", "-Dorg.sqlite.tmpdir=" + home, "-cp",
                System.getProperty("java.class.path"), KilledSetup.class.getName(), fixture.file.toString(),
                String.valueOf(boundary))
            .redirectErrorStream(true).redirectOutput(output.toFile()).start();
        int exit = child.waitFor();
        assertThat(exit).as("boundary %s: %s", boundary, Files.readString(output))
            .isIn(KilledSetup.HALTED, KilledSetup.OPENED);
        try (HistoryStore store = fixture.opened()) {
            assertThat(fixture.query("SELECT count(*) FROM sqlite_master WHERE type IN ('table', 'view', 'index') "
                + "AND name NOT LIKE 'sqlite_%'")).as("boundary %s", boundary).isEqualTo(WHOLE);
            assertThat(fixture.query("PRAGMA user_version")).isEqualTo("1");
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, "rooms/lounge", Fixture.room(5, "a"));
            assertThat(store.events(0, 10)).hasSize(1);
        }
        return exit == KilledSetup.HALTED;
    }
}
