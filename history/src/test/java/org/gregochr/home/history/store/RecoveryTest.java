package org.gregochr.home.history.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assumptions.assumeThat;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.AbstractQueuedSynchronizer;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.locks.ReentrantLock;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** What a restart finds: a journal left by a kill, a file closed cleanly, and a stop with a write waiting. */
class RecoveryTest {

    private static final int ID_AT = 68;
    private static final int PAGE = 4_096;
    private static final int PAGE_SIZE_AT = 16;

    @TempDir
    Path folder;

    private static Path beside(Path file, String suffix) {
        return file.resolveSibling(file.getFileName() + suffix);
    }

    /** The file and its journal as a kill in the middle of a transaction leaves them: pages already spilled. */
    private Fixture killedInATransaction(String... before) throws IOException, SQLException {
        Fixture source = new Fixture(Files.createTempDirectory(folder, "source"));
        Fixture left = new Fixture(Files.createTempDirectory(folder, "left"));
        source.execute(before);
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + source.file);
                Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA journal_mode = DELETE");
            statement.execute("PRAGMA cache_size = 1");
            connection.setAutoCommit(false);
            statement.execute("CREATE TABLE spill (x TEXT)");
            for (int i = 0; i < 200; i++) {
                statement.execute("INSERT INTO spill VALUES (hex(randomblob(2000)))");
            }
            Files.copy(source.file, left.file);
            Files.copy(beside(source.file, "-journal"), beside(left.file, "-journal"));
            connection.rollback();
        }
        return left;
    }

    @Test
    void ourOwnFileWithAJournalLeftByAKillOpens() throws Exception {
        Fixture ours = killedInATransaction("PRAGMA application_id = " + Schema.APPLICATION_ID,
            "CREATE TABLE schema_meta (id INTEGER PRIMARY KEY, oldest_writer INTEGER, probed TEXT)",
            "DROP TABLE schema_meta");
        try (HistoryStore store = ours.opened()) {
            ours.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, "rooms/lounge", Fixture.room(5, "a"));

            assertThat(store.events(0, 10)).hasSize(1);
        }
        assertThat(beside(ours.file, "-journal")).doesNotExist();
    }

    @Test
    void aFileHalfMadeWhenItWasKilledOpens() throws Exception {
        Fixture half = killedInATransaction("PRAGMA user_version = 0");
        // one page with no mark is all that switching to the write-ahead log writes
        try (FileChannel file = FileChannel.open(half.file, StandardOpenOption.WRITE)) {
            file.truncate(PAGE);
        }
        try (HistoryStore store = half.opened()) {
            assertThat(half.query("PRAGMA user_version")).isEqualTo("1");
            assertThat(store.events(0, 10)).isEmpty();
        }
    }

    @Test
    void anotherProgramsFileWithAJournalIsNotOursAndNeitherFileIsTouched() throws Exception {
        Fixture theirs = killedInATransaction("PRAGMA application_id = 7", "CREATE TABLE theirs (x)");
        byte[] database = Files.readAllBytes(theirs.file);
        byte[] journal = Files.readAllBytes(beside(theirs.file, "-journal"));
        try (HistoryStore store = theirs.store()) {
            assertThatThrownBy(store::open).isInstanceOfSatisfying(StoreException.class,
                failure -> assertThat(failure.trouble()).isEqualTo(Trouble.BAD_FILE));
        }
        assertThat(Files.readAllBytes(theirs.file)).isEqualTo(database);
        assertThat(Files.readAllBytes(beside(theirs.file, "-journal"))).isEqualTo(journal);
    }

    @Test
    void theHeaderSaysWhetherAFileMayBeOurs() throws Exception {
        Path file = folder.resolve("header");
        Files.createFile(file);
        assertThat(Header.mayBeOurs(file)).isTrue();
        Files.write(file, new byte[10]);
        assertThat(Header.mayBeOurs(file)).isFalse();
        Files.write(file, new byte[200]);
        assertThat(Header.mayBeOurs(file)).isFalse();
        Fixture plain = new Fixture(Files.createTempDirectory(folder, "plain"));
        plain.execute("CREATE TABLE t (x)");
        assertThat(Header.mayBeOurs(plain.file)).as("two pages without a mark").isFalse();
        byte[] marked = Files.readAllBytes(plain.file);
        ByteBuffer.wrap(marked).putInt(ID_AT, Schema.APPLICATION_ID);
        Files.write(file, marked);
        assertThat(Header.mayBeOurs(file)).isTrue();
        ByteBuffer.wrap(marked).putInt(ID_AT, 0);
        Files.write(file, Arrays.copyOf(marked, PAGE));
        assertThat(Header.mayBeOurs(file)).as("one page without a mark").isTrue();
        // a page size of 1 stands for 65,536
        ByteBuffer.wrap(marked).putShort(PAGE_SIZE_AT, (short) 1);
        Files.write(file, Arrays.copyOf(marked, 2 * PAGE));
        assertThat(Header.mayBeOurs(file)).isTrue();
        assertThatThrownBy(() -> Header.mayBeOurs(folder)).isInstanceOfSatisfying(StoreException.class,
            failure -> assertThat(failure.trouble()).isEqualTo(Trouble.CANNOT_WRITE));
    }

    /**
     * The folder as the box has it: 2750, the file 0640. It is read here by the owner; a reader without write
     * permission to the folder can read only while the app runs, or last night's copy.
     */
    @Test
    void aFileClosedCleanlyHasNoLogAndOpensForReadingAlone() throws Exception {
        Path home = Files.createTempDirectory(folder, "home");
        assumeThat(home.getFileSystem().supportedFileAttributeViews()).contains("unix");
        Files.setAttribute(home, "unix:mode", 02750);
        Fixture fixture = new Fixture(home);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, "rooms/lounge", Fixture.room(5, "a"));
        }
        assertThat(beside(fixture.file, "-wal")).doesNotExist();
        assertThat(beside(fixture.file, "-shm")).doesNotExist();
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(fixture.file)))
            .isEqualTo("rw-r-----");

        try (HistoryStore store = fixture.store()) {
            assertThat(store.events(0, 10)).as("read with nothing written yet").hasSize(1);
        }
        try (HistoryStore store = fixture.opened()) {
            store.probe();
            assertThat(store.events(0, 10)).hasSize(1);
        }
    }

    @Test
    void aWriteWaitingBehindAStopIsRefusedAndNothingOpensAgain() throws Exception {
        Fixture fixture = new Fixture(folder);
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        List<String> opened = new ArrayList<>();
        fixture.opener = (url, properties) -> {
            opened.add(url);
            inside.countDown();
            // longer than the test waits for anything, so a slow run cannot let the open go on by itself
            await(release, 2 * TestPatience.NETWORK_SECONDS, "the open to be let go");
            return DriverManager.getConnection(url, properties);
        };
        HistoryStore store = fixture.store();
        AtomicReference<Throwable> first = new AtomicReference<>();
        AtomicReference<Throwable> late = new AtomicReference<>();
        Thread writing = thread(first, store::open);
        writing.start();
        await(inside, TestPatience.NETWORK_SECONDS, "the open to begin");
        Thread stopping = thread(new AtomicReference<>(), store::close);
        stopping.start();
        queuedForTheLock("the stop to wait for the store", stopping);
        Thread sending = thread(late, () -> fixture.state(store, Fixture.SONOS, 2, "rooms/lounge", "{}"));
        sending.start();
        queuedForTheLock("the write to wait behind the stop", sending);
        release.countDown();
        finished("the open", writing);
        finished("the stop", stopping);
        finished("the write", sending);

        assertThat(first.get()).isNull();
        assertThat(late.get()).isInstanceOf(IllegalStateException.class).hasMessage("The history's store is closed");
        assertThat(opened).hasSize(1);
    }

    /** What a thread of the last test does. */
    @FunctionalInterface
    private interface Task {
        void run() throws Exception;
    }

    private static Thread thread(AtomicReference<Throwable> failed, Task task) {
        return new Thread(() -> {
            try {
                task.run();
            } catch (Exception e) {
                failed.set(e);
            }
        });
    }

    /**
     * Until the thread is queued for a lock: not merely waiting, which a class being loaded or a latch would also
     * show. The store's lock is the only one it can queue for, and nothing of the store shows who is queued.
     */
    private static void queuedForTheLock(String what, Thread thread) {
        Eventually.await(what, () -> LockSupport.getBlocker(thread) instanceof AbstractQueuedSynchronizer blocker
            && blocker.getClass().getEnclosingClass() == ReentrantLock.class);
    }

    private static void finished(String what, Thread thread) throws InterruptedException {
        assertThat(thread.join(TestPatience.NETWORK)).as(what + " ended").isTrue();
    }

    private static void await(CountDownLatch latch, long seconds, String what) {
        try {
            assertThat(latch.await(seconds, TimeUnit.SECONDS)).as(what).isTrue();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
