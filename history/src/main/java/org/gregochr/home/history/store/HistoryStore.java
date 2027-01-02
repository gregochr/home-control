package org.gregochr.home.history.store;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The history's database. Every write is one transaction holding the event and the stream's position, and returns
 * only when it is committed; there is no queue in memory to lose. If a write throws, the caller must not move its
 * position: all of the write or none of it was kept, and giving it again is harmless either way.
 *
 * <p><b>Threads.</b> The store is safe for any thread. It expects one thread for each service's stream, calling
 * {@link #event}, {@link #snapshot}, {@link #heartbeat}, {@link #disconnected}, {@link #paused},
 * {@link #unreadable} and {@link #skipped} for that service; {@link #pausing} may come from any thread. Writes of
 * all of them are taken one at a time. The reads
 * ({@link #events}, {@link #gaps}, {@link #streams}) may come from any number of other threads, each on a read-only
 * connection of its own, and do not wait for writes. {@link #open}, {@link #probe} and {@link #close} may come from
 * any thread. {@link #close} is final: any call after it is an {@link IllegalStateException}.
 */
public final class HistoryStore implements AutoCloseable {

    private final StoreSettings settings;
    private final Database database;
    private final TroubleLog log;
    private final ReentrantLock lock = new ReentrantLock();
    private final Breaks breaks = new Breaks();
    private final Streams streams;
    private volatile boolean closed;

    /**
     * Creates a store; nothing is opened until {@link #open} or the first call.
     *
     * @param settings the file and the sources of time
     */
    public HistoryStore(StoreSettings settings) {
        this.settings = settings;
        this.database = new Database(settings);
        this.log = new TroubleLog(settings.ticker());
        this.streams = new Streams(settings.ticker());
    }

    /**
     * Opens the file and brings its schema up to date.
     *
     * @throws StoreException if it cannot be used
     */
    public void open() throws StoreException {
        write("open", null, connection -> null);
    }

    /**
     * The saved position of a service, to resume from. It only reads, so it works on a full disk; call
     * {@link #open} first.
     *
     * @param service the service
     * @return the position, or empty if nothing of it was ever stored
     * @throws StoreException if it cannot be read
     */
    public Optional<Followed> followed(String service) throws StoreException {
        refuseClosed();
        return Optional.ofNullable(database.read(connection -> new Writer(connection).stream(service)));
    }

    /**
     * Stores an event that is not a snapshot.
     *
     * @param header its header
     * @param data the text of its {@code data} member
     * @throws StoreException if it may not have been kept
     * @throws OutOfOrder if no snapshot of its epoch was stored; the event counts as lost
     */
    public void event(EventHeader header, String data) throws StoreException {
        Objects.requireNonNull(data, "data");
        long entered = settings.ticker().getAsLong();
        lock.lock();
        try {
            Instant now = settings.clock().instant();
            String service = header.service();
            breaks.connected(service);
            String last = streams.heard(service);
            boolean follows = streams.follows(service, header.seq());
            boolean stored;
            try {
                stored = write(storing(service), service, connection -> {
                    Recorder recorder = new Recorder(new Writer(connection), now);
                    if (!follows) {
                        recorder.breakAll(service, last);
                    }
                    return recorder.event(header, data, last);
                });
            } catch (StoreException e) {
                streams.lose(service, header.seq());
                throw e;
            } catch (OutOfOrder e) {
                // it is of another run, so its number says nothing of what may follow on
                streams.loseAll(service);
                log.outOfOrder(service, header.seq());
                throw e;
            }
            if (stored) {
                saved(service, header.ts(), entered);
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * Stores what a snapshot shows to have changed, and the gap before it. If the service's clock has moved back since
     * the stream was last heard, the gap's end is not known: see {@link Gap}.
     *
     * @param header its header
     * @param data the text of its {@code data} member
     * @throws StoreException if it may not have been kept
     * @throws IllegalArgumentException if the data has no resources that can be read, or is more than 8 MB; it
     *     then counts as unreadable
     */
    public void snapshot(EventHeader header, String data) throws StoreException {
        String resources = data.length() > StateJson.MAX_SNAPSHOT_CHARS ? null
            : StateJson.members(data).get("resources");
        if (resources == null || !resources.startsWith("{")) {
            log.refused(header.service());
            unreadable(header.service());
            throw new IllegalArgumentException("A snapshot without resources");
        }
        Map<String, String> states = StateJson.members(resources);
        // read before any wait for the lock, which would count as time the service's clock did not
        long entered = settings.ticker().getAsLong();
        lock.lock();
        try {
            Instant now = settings.clock().instant();
            String service = header.service();
            breaks.connected(service);
            String last = streams.heard(service);
            GapReason why = breaks.why(service);
            Long ran = streams.ran(service, entered);
            try {
                write(storing(service), service, connection -> {
                    new Recorder(new Writer(connection), now).snapshot(header, states, last, ran, why);
                    return null;
                });
            } catch (StoreException e) {
                streams.loseAll(service);
                throw e;
            }
            saved(service, header.ts(), entered);
            log.taken(service);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Notes that a stream is alive, without saying up to when it has been heard: when it was last heard stands
     * still. Call it only after an event or snapshot of the connection, or on a connection that resumed. It saves at
     * most once a minute, and the first time after a disconnect or {@link #pausing} that left a reason to clear.
     *
     * @param service the service
     * @throws StoreException if it was due to be saved and could not be
     */
    public void heartbeat(String service) throws StoreException {
        beat(service, null);
    }

    /**
     * Notes that a stream is alive and that the service had sent every event up to a time of its own: the stream was
     * last heard then, never by the store's clock, and also when that is earlier than the last event's time, as the
     * service's clock has stepped back. It moves nothing while something of the service is lost. The time is only
     * ever compared with other times of the same service. One that cannot be written in the database's form counts
     * as none. Otherwise as {@link #heartbeat(String)}.
     *
     * @param service the service
     * @param upTo the service's time
     * @throws StoreException if it was due to be saved and could not be
     */
    public void heartbeat(String service, Instant upTo) throws StoreException {
        Objects.requireNonNull(upTo, "upTo");
        beat(service, Times.writable(upTo) ? upTo : null);
    }

    private void beat(String service, Instant upTo) throws StoreException {
        long entered = settings.ticker().getAsLong();
        lock.lock();
        try {
            refuseClosed();
            breaks.connected(service);
            streams.follow(service);
            if (upTo != null && !streams.isLost(service)) {
                stepBack(service, upTo);
                streams.hear(service, Times.text(upTo), entered);
            }
            if (streams.saveDue(service)) {
                save(service, true, false);
                // a service that lost something has not resumed: its next gap keeps the reason
                if (!streams.isLost(service)) {
                    breaks.resumed(service);
                }
                streams.saved(service);
            }
        } finally {
            lock.unlock();
        }
    }

    /** Before a heartbeat's time counts: see {@link Recorder#heartbeat}. */
    private void stepBack(String service, Instant upTo) throws StoreException {
        String last = streams.heard(service);
        // the file is only read for a time not heard in this run, and else only for a time that is earlier
        if (last != null && !Recorder.steppedBack(last, upTo)) {
            return;
        }
        Instant now = settings.clock().instant();
        write("save:" + service, null, connection -> {
            new Recorder(new Writer(connection), now).heartbeat(service, last, upTo);
            return null;
        });
    }

    /**
     * Notes why a stream that lost nothing itself is being paused, so that its next gap says so if the service no
     * longer holds what was missed. Only a trouble that stops all writing for a while names a reason: disk low, or
     * cannot write. It writes nothing. A committed event or snapshot of a later connection clears it, and so does a
     * heartbeat of one, if nothing of the service was lost: what the paused connection still hands over does not. A
     * reason of the service's own loss comes first.
     *
     * @param service the service
     * @param trouble what stopped the writing
     */
    public void pausing(String service, Trouble trouble) {
        Objects.requireNonNull(trouble, "trouble");
        lock.lock();
        try {
            refuseClosed();
            breaks.pausing(service, trouble);
            // the first heartbeat after the pause must be saved, or it could not clear the reason
            streams.saveNext(service);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Notes that a stream's connection ended, and saves when it was last heard.
     *
     * @param service the service
     * @throws StoreException if it could not be saved
     */
    public void disconnected(String service) throws StoreException {
        lock.lock();
        try {
            if (breaks.ended(service)) {
                streams.saveNext(service);
            }
            save(service, false, false);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Notes that a stream is being paused: a held-back ramp state is stored, and when the stream was last heard.
     *
     * @param service the service
     * @throws StoreException if it could not be saved; what was held back stays held back
     */
    public void paused(String service) throws StoreException {
        lock.lock();
        try {
            save(service, false, true);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Notes that an event could not be read. It names the next gap's reason, and as nothing says which resource it
     * was of, nothing of the service is taken to follow on from what came before it.
     *
     * @param service the service
     */
    public void unreadable(String service) {
        passedOver(service, GapReason.UNREADABLE_EVENT);
    }

    /**
     * Notes that an event was read but skipped because the store cannot take it. As {@link #unreadable}, with the
     * gap's reason {@code fault}, which a following {@link #unreadable} leaves standing.
     *
     * @param service the service
     */
    public void skipped(String service) {
        passedOver(service, GapReason.FAULT);
    }

    private void passedOver(String service, GapReason reason) {
        lock.lock();
        try {
            refuseClosed();
            breaks.passedOver(service, reason);
            streams.loseAll(service);
            Instant now = settings.clock().instant();
            String last = streams.heard(service);
            write(noting(service), null, connection -> {
                new Recorder(new Writer(connection), now).breakAll(service, last);
                return null;
            });
        } catch (StoreException e) {
            // already logged; the next event that is stored breaks it, as the service stays in the lost ones
        } finally {
            lock.unlock();
        }
    }

    /**
     * A small write, tried while in trouble to see whether it is over.
     *
     * @throws StoreException while it is not
     */
    public void probe() throws StoreException {
        lock.lock();
        try {
            String now = Times.text(settings.clock().instant());
            write("probe", null, connection -> {
                new Writer(connection).probe(now);
                return null;
            });
        } finally {
            lock.unlock();
        }
    }

    /**
     * Stored rows in the order they were stored.
     *
     * @param afterId rows after this number
     * @param limit at most this many
     * @return the rows
     * @throws StoreException if they cannot be read
     */
    public List<StoredEvent> events(long afterId, int limit) throws StoreException {
        refuseClosed();
        return database.read(connection -> Reader.events(connection, afterId, limit));
    }

    /**
     * Every gap, oldest first.
     *
     * @return the gaps
     * @throws StoreException if they cannot be read
     */
    public List<Gap> gaps() throws StoreException {
        refuseClosed();
        return database.read(Reader::gaps);
    }

    /**
     * How far each service has been followed.
     *
     * @return the positions
     * @throws StoreException if they cannot be read
     */
    public List<Followed> streams() throws StoreException {
        refuseClosed();
        return database.read(Reader::streams);
    }

    /**
     * Stops, for good: stores every held-back state and when each stream was last heard, then closes. A service that
     * cannot be saved is logged, its held-back states stay in the file for the next run, and the others are still
     * saved.
     */
    @Override
    public void close() {
        lock.lock();
        try {
            if (closed) {
                return;
            }
            for (String service : streams.followed()) {
                saveOnClose(service);
            }
        } finally {
            closed = true;
            database.close();
            lock.unlock();
        }
    }

    private void saveOnClose(String service) {
        try {
            save(service, false, true);
        } catch (StoreException e) {
            // already logged by the write
        }
    }

    private void save(String service, boolean connected, boolean flush) throws StoreException {
        String last = streams.heard(service);
        Instant now = settings.clock().instant();
        write("save:" + service, null, connection -> {
            Writer writer = new Writer(connection);
            if (flush) {
                writer.flush(service);
            } else {
                new Recorder(writer, now).flushStale(service);
            }
            Followed position = writer.stream(service);
            if (position != null) {
                String lastHeard = last == null ? position.lastHeard() : last;
                writer.stream(new Followed(service, position.epoch(), position.seq(), lastHeard, connected));
            }
            return null;
        });
    }

    /** After a commit that moved a stream on: what was wrong before it is over. */
    private void saved(String service, Instant ts, long entered) {
        streams.found(service);
        streams.follow(service);
        streams.hear(service, Times.text(ts), entered);
        streams.saved(service);
        breaks.stored(service);
        log.agreed(service);
        // a stored event or snapshot writes the stream's row too
        log.worked("save:" + service);
        // and what an unreadable event could not be noted by is done by it
        log.worked(noting(service));
    }

    private static String noting(String service) {
        return "unreadable:" + service;
    }

    private static String storing(String service) {
        return "store:" + service;
    }

    /**
     * One transaction.
     *
     * @param name which write it is, for the log
     * @param losing the service that loses an event or snapshot if it fails, or null
     */
    private <T> T write(String name, String losing, Database.Work<T> work) throws StoreException {
        lock.lock();
        try {
            refuseClosed();
            T result = safely(work);
            breaks.worked();
            log.worked(name);
            // what opening or probing could not do, any write that works has done
            log.worked("open");
            log.worked("probe");
            return result;
        } catch (StoreException e) {
            log.failed(name, e);
            breaks.failed(e.trouble(), losing);
            throw e;
        } finally {
            lock.unlock();
        }
    }

    /** Whatever else is thrown inside a write is a fault: it must be said, and the transaction is rolled back. */
    private <T> T safely(Database.Work<T> work) throws StoreException {
        try {
            return database.write(work);
        } catch (OutOfOrder e) {
            throw e;
        } catch (RuntimeException e) {
            throw new StoreException(Trouble.FAULT, e.getClass().getSimpleName());
        }
    }

    private void refuseClosed() {
        if (closed) {
            throw new IllegalStateException("The history's store is closed");
        }
    }
}
