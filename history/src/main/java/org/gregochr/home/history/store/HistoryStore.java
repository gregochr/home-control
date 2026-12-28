package org.gregochr.home.history.store;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;

import org.gregochr.home.platform.core.time.Deadline;

/**
 * The history's database. Every write is one transaction holding the event and the stream's position, and returns
 * only when it is committed; there is no queue in memory to lose. If a write throws, nothing of it was kept and the
 * caller must not move its position.
 *
 * <p><b>Threads.</b> The store is safe for any thread. It expects one thread for each service's stream, calling
 * {@link #event}, {@link #snapshot}, {@link #heartbeat}, {@link #disconnected}, {@link #paused} and
 * {@link #unreadable} for that service; writes of all of them are taken one at a time. The reads
 * ({@link #events}, {@link #gaps}, {@link #streams}) may come from any number of other threads, each on a read-only
 * connection of its own, and do not wait for writes. {@link #open}, {@link #probe} and {@link #close} may come from
 * any thread.
 */
public final class HistoryStore implements AutoCloseable {

    private static final Duration HEARD_EVERY = Duration.ofMinutes(1);

    private final StoreSettings settings;
    private final Database database;
    private final TroubleLog log;
    private final ReentrantLock lock = new ReentrantLock();
    private final Map<String, String> heard = new HashMap<>();
    private final Map<String, Deadline> saveHeard = new HashMap<>();
    private final Map<String, GapReason> breaks = new HashMap<>();

    /**
     * Creates a store; nothing is opened until {@link #open} or the first call.
     *
     * @param settings the file and the sources of time
     */
    public HistoryStore(StoreSettings settings) {
        this.settings = settings;
        this.database = new Database(settings);
        this.log = new TroubleLog(settings.ticker());
    }

    /**
     * Opens the file and brings its schema up to date.
     *
     * @throws StoreException if it cannot be used
     */
    public void open() throws StoreException {
        write(connection -> null);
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
        return Optional.ofNullable(database.read(connection -> new Writer(connection).stream(service)));
    }

    /**
     * Stores an event that is not a snapshot.
     *
     * @param header its header
     * @param data the text of its {@code data} member
     * @throws StoreException if nothing was kept
     * @throws IllegalStateException if no snapshot of its epoch was stored
     */
    public void event(EventHeader header, String data) throws StoreException {
        lock.lock();
        try {
            String now = now();
            write(connection -> {
                new Recorder(new Writer(connection), now).event(header, data);
                return null;
            });
            saved(header.service(), now);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Stores what a snapshot shows to have changed, and the gap before it.
     *
     * @param header its header
     * @param data the text of its {@code data} member
     * @throws StoreException if nothing was kept
     * @throws IllegalArgumentException if the data has no resources that can be read
     */
    public void snapshot(EventHeader header, String data) throws StoreException {
        String resources = StateJson.members(data).get("resources");
        if (resources == null || !resources.startsWith("{")) {
            throw new IllegalArgumentException("A snapshot without resources");
        }
        Map<String, String> states = StateJson.members(resources);
        lock.lock();
        try {
            String now = now();
            String last = heard.get(header.service());
            GapReason why = breaks.getOrDefault(header.service(), GapReason.UNKNOWN);
            write(connection -> {
                new Recorder(new Writer(connection), now).snapshot(header, states, last, why);
                return null;
            });
            saved(header.service(), now);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Notes that a stream is alive; saved at most once a minute. Call it only after an event or snapshot of the
     * connection, or on a connection that resumed: before a snapshot it would shorten that snapshot's gap.
     *
     * @param service the service
     * @throws StoreException if it was due to be saved and could not be
     */
    public void heartbeat(String service) throws StoreException {
        lock.lock();
        try {
            String now = now();
            heard.put(service, now);
            Deadline due = saveHeard.get(service);
            if (due == null || due.hasPassed()) {
                save(service, true, false);
                saveHeard.put(service, Deadline.after(settings.ticker(), HEARD_EVERY));
            }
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
     * Notes that an event could not be read, which names the next gap's reason.
     *
     * @param service the service
     */
    public void unreadable(String service) {
        lock.lock();
        try {
            breaks.put(service, GapReason.UNREADABLE_EVENT);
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
            String now = now();
            write(connection -> {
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
        return database.read(connection -> Reader.events(connection, afterId, limit));
    }

    /**
     * Every gap, oldest first.
     *
     * @return the gaps
     * @throws StoreException if they cannot be read
     */
    public List<Gap> gaps() throws StoreException {
        return database.read(Reader::gaps);
    }

    /**
     * How far each service has been followed.
     *
     * @return the positions
     * @throws StoreException if they cannot be read
     */
    public List<Followed> streams() throws StoreException {
        return database.read(Reader::streams);
    }

    /**
     * Stops: stores every held-back state and when each stream was last heard, then closes. A failure is logged and
     * the held-back states stay in the file for the next run.
     */
    @Override
    public void close() {
        lock.lock();
        try {
            for (String service : List.copyOf(heard.keySet())) {
                save(service, false, true);
            }
        } catch (StoreException e) {
            log.failed(e);
        } finally {
            database.close();
            lock.unlock();
        }
    }

    private void save(String service, boolean connected, boolean flush) throws StoreException {
        String last = heard.get(service);
        write(connection -> {
            Writer writer = new Writer(connection);
            if (flush) {
                writer.flush(service);
            }
            Followed position = writer.stream(service);
            if (position != null) {
                String lastHeard = last == null ? position.lastHeard() : Times.later(last, position.lastHeard());
                writer.stream(new Followed(service, position.epoch(), position.seq(), lastHeard, connected));
            }
            return null;
        });
    }

    /** After a commit that moved a stream on: what was wrong before it is over. */
    private void saved(String service, String now) {
        heard.put(service, now);
        saveHeard.put(service, Deadline.after(settings.ticker(), HEARD_EVERY));
        breaks.remove(service);
    }

    private <T> T write(Database.Work<T> work) throws StoreException {
        lock.lock();
        try {
            T result = database.write(work);
            log.worked();
            return result;
        } catch (StoreException e) {
            log.failed(e);
            if (e.trouble() == Trouble.DISK_LOW) {
                heard.keySet().forEach(service -> breaks.put(service, GapReason.DISK));
            }
            throw e;
        } finally {
            lock.unlock();
        }
    }

    private String now() {
        return Times.text(settings.clock().instant());
    }
}
