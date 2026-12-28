package org.gregochr.home.sonos.relay;

import java.net.InetAddress;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Waiter;

/**
 * One station: a ring of its last {@link #KEPT} of audio that every listener reads by position, filled by the one
 * thread that owns the upstream connection (docs/STEP-11.md 3.4). That thread runs only while someone listens or has
 * asked in the last {@link #LINGER}. The lock guards the fields and is never held across any input or output.
 */
public final class Station implements RelayStation {

    /** How long the upstream stays open after the last listener or request. */
    public static final Duration LINGER = Duration.ofSeconds(60);

    /** The playing time of audio kept. */
    static final Duration KEPT = Duration.ofSeconds(60);
    /** The most bytes of audio kept. */
    static final int KEPT_BYTES = 4 * 1_024 * 1_024;

    private final StationAddress address;
    private final LongSupplier ticker;
    private final Waiter waiter;
    private final Stations stations;
    private final Upstream upstream;

    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();
    private final AudioRing ring = new AudioRing(KEPT_BYTES, KEPT);
    final History history;

    private Upstream.Stream current;
    private Thread owner;
    private boolean running;
    private boolean closed;
    private boolean refused;
    private int listeners;
    /** The connections open now, by the address they came from. */
    private final Map<InetAddress, Integer> serving = new HashMap<>();
    private long idleSince;
    private long startedAt;
    private long lastAudioAt;
    private boolean heardAudio;
    private Duration silenceLimit = Puller.SILENCE_LEAST;
    private Verdict verdict = Verdict.PENDING;
    private String contentType;

    Station(long number, StationAddress address, Upstream upstream, LongSupplier ticker, Waiter waiter,
            Stations stations) {
        this.history = new History(number, stations);
        this.address = address;
        this.ticker = ticker;
        this.waiter = waiter;
        this.stations = stations;
        this.upstream = upstream;
    }

    /**
     * Opens the station if it is not open and waits for audio to flow.
     *
     * @param deadline when to give up
     * @return true if valid audio is flowing
     */
    @Override
    public boolean awaitAudio(Deadline deadline) {
        return openAndAwait(deadline, this::flowingLocked);
    }

    /**
     * Opens the station if it is not open and waits for it to be judged.
     *
     * @param deadline when to give up
     * @return the verdict so far
     */
    @Override
    public Verdict awaitVerdict(Deadline deadline) {
        openAndAwait(deadline, () -> verdict != Verdict.PENDING);
        return verdict();
    }

    /**
     * Adds a listener, opening the station if it is not open.
     *
     * @param from the listener's address
     * @return the listener, or empty if the station is closed, unsuitable or there is no room for it
     */
    public Optional<Listener> listen(InetAddress from) {
        lock.lock();
        try {
            if (!ensureRunning()) {
                refused = !closed && verdict != Verdict.UNSUITABLE;
                return Optional.empty();
            }
            listeners++;
            serving.merge(from, 1, Integer::sum);
            history.cuts.listener(from);
            history.connected(from, ticker.getAsLong());
            return Optional.of(new Listener(this, from));
        } finally {
            lock.unlock();
        }
    }

    @Override
    public boolean listening() {
        return locked(() -> listeners > 0);
    }

    @Override
    public Set<InetAddress> listeningFrom() {
        return locked(() -> Set.copyOf(serving.keySet()));
    }

    @Override
    public boolean refused() {
        return locked(() -> refused);
    }

    /** Whether valid audio has arrived within the silence that would count as a cut. */
    public boolean flowing() {
        return locked(this::flowingLocked);
    }

    /** How long there has been no audio: since the last of it, or since opening. Zero when not open. */
    @Override
    public Duration silence() {
        lock.lock();
        try {
            if (!running) {
                return Duration.ZERO;
            }
            return Duration.ofNanos(ticker.getAsLong() - (heardAudio ? lastAudioAt : startedAt));
        } finally {
            lock.unlock();
        }
    }

    /** The joins that found no match in the last ten minutes. */
    @Override
    public int failedJoins() {
        return locked(() -> history.failedJoins(ticker.getAsLong()));
    }

    @Override
    public void identified(Object station) {
        lock.lock();
        try {
            history.cuts.identified(station);
        } finally {
            lock.unlock();
        }
    }

    /** The verdict so far. */
    @Override
    public Verdict verdict() {
        return locked(() -> verdict);
    }

    /** The upstream's content type, once it has answered. */
    public Optional<String> contentType() {
        return locked(() -> Optional.ofNullable(contentType));
    }

    /**
     * Whether a listener from an address has connected.
     *
     * @param from the address
     * @param since a ticker reading; only a connection at or after it counts
     * @return true if one has
     */
    @Override
    public boolean connectedSince(InetAddress from, long since) {
        return locked(() -> history.connectedSince(from, since));
    }

    /** The latest connections that ended, oldest first. */
    @Override
    public List<Ending> endings() {
        return locked(history::endings);
    }

    /** Stops the station for good: its upstream is closed and its listeners end. */
    public void close() {
        Upstream.Stream stream;
        Thread thread;
        lock.lock();
        try {
            closed = true;
            stream = current;
            thread = owner;
            changed.signalAll();
        } finally {
            lock.unlock();
        }
        if (stream != null) {
            stream.close();
        }
        Stations.stop(thread);
    }

    /** Reads with the lock held. */
    <T> T locked(Supplier<T> read) {
        lock.lock();
        try {
            return read.get();
        } finally {
            lock.unlock();
        }
    }

    private boolean openAndAwait(Deadline deadline, BooleanSupplier ready) {
        lock.lock();
        try {
            // A station that cannot be started is not running, so nothing is waited for.
            ensureRunning();
            idleSince = ticker.getAsLong();
            while (!ready.getAsBoolean() && running && !closed && !deadline.hasPassed()) {
                waiter.awaitUntil(changed, deadline);
            }
            return ready.getAsBoolean();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            lock.unlock();
        }
    }

    /** Starts the upstream thread if there is none. Call with the lock held. */
    private boolean ensureRunning() {
        if (closed || verdict == Verdict.UNSUITABLE) {
            return false;
        }
        if (running) {
            return true;
        }
        if (!stations.claim(this)) {
            return false;
        }
        running = true;
        refused = false;
        heardAudio = false;
        silenceLimit = Puller.SILENCE_LEAST;
        startedAt = ticker.getAsLong();
        idleSince = startedAt;
        // Its own puller: the gaps and failures of an earlier run are not carried over.
        owner = Thread.ofVirtual().name("relay-station").unstarted(new Puller(this, upstream, ticker));
        owner.start();
        return true;
    }

    private boolean flowingLocked() {
        return running && !closed && heardAudio && ticker.getAsLong() - lastAudioAt < silenceLimit.toNanos();
    }

    private boolean wantedLocked() {
        return !closed && verdict != Verdict.UNSUITABLE
            && (listeners > 0 || ticker.getAsLong() - idleSince < LINGER.toNanos());
    }

    /** A cut left unhealed by the stop is sent by the caller, once it has let the lock go. */
    private void stoppedLocked() {
        running = false;
        ring.clear();
        stations.release(this);
        changed.signalAll();
        history.cuts.abandon();
    }

    // What the upstream thread uses.

    StationAddress address() {
        return address;
    }

    /** Whether to go on; a "no" ends the thread in the same step, so that a new listener starts another. */
    boolean carryOn() {
        lock.lock();
        try {
            if (wantedLocked()) {
                return true;
            }
            stoppedLocked();
        } finally {
            lock.unlock();
        }
        history.cuts.send();
        return false;
    }

    /** Releases the station if its thread ends any other way than {@link #carryOn}. */
    void ownerEnded() {
        lock.lock();
        try {
            // Another owner means that this thread was given up already and a new run has begun.
            if (owner == Thread.currentThread()) {
                stoppedLocked();
            }
        } finally {
            lock.unlock();
        }
        history.cuts.send();
    }

    boolean wanted() {
        return locked(this::wantedLocked);
    }

    /** Publishes the open stream so that closing can end it; false if the station closed meanwhile. */
    boolean attach(Upstream.Stream stream) {
        lock.lock();
        try {
            current = stream;
            history.cuts.connected();
            return !closed;
        } finally {
            lock.unlock();
        }
    }

    /**
     * A connection has ended. One that leaves listeners to a station that has played, and will be tried again, is a
     * cut.
     */
    void detach() {
        lock.lock();
        try {
            current = null;
            if (running && !closed && heardAudio && listeners > 0 && verdict != Verdict.UNSUITABLE) {
                history.cuts.begin(lastAudioAt, serving.keySet());
            }
        } finally {
            lock.unlock();
        }
    }

    /** Waits before the next connection, but not past the moment the station stops being wanted. */
    void pause(Duration delay) {
        lock.lock();
        try {
            Deadline until = Deadline.after(ticker, delay);
            while (!until.hasPassed() && wantedLocked()) {
                Deadline wake = listeners > 0 ? until
                    : until.earlier(Deadline.at(ticker, idleSince + LINGER.toNanos()));
                waiter.awaitUntil(changed, wake);
            }
        } catch (InterruptedException e) {
            // Only closing interrupts the thread.
            Thread.currentThread().interrupt();
            closed = true;
        } finally {
            lock.unlock();
        }
    }

    boolean holdsAudio() {
        return locked(() -> ring.end() > ring.base());
    }

    byte[] held() {
        return locked(ring::held);
    }

    long audioNanos() {
        return locked(ring::audioNanos);
    }

    void append(byte[] data, int from, int length) {
        lock.lock();
        try {
            long before = ring.audioNanos();
            ring.append(data, from, length);
            if (ring.audioNanos() > before) {
                heardAudio = true;
                lastAudioAt = ticker.getAsLong();
                changed.signalAll();
                history.cuts.heal(lastAudioAt);
            }
        } finally {
            lock.unlock();
        }
        history.cuts.send();
    }

    Set<String> titlesReplaced(long overlap) {
        return locked(() -> ring.titlesReplaced(overlap));
    }

    void title(String title) {
        lock.lock();
        try {
            ring.title(title);
        } finally {
            lock.unlock();
        }
    }

    void dropPartialFrame() {
        lock.lock();
        try {
            ring.dropPartialFrame();
        } finally {
            lock.unlock();
        }
    }

    void joinFailed() {
        lock.lock();
        try {
            history.joinFailed(ticker.getAsLong());
            history.cuts.joinFailed();
        } finally {
            lock.unlock();
        }
    }

    void silenceLimit(Duration limit) {
        lock.lock();
        try {
            silenceLimit = limit;
        } finally {
            lock.unlock();
        }
    }

    void contentType(String type) {
        lock.lock();
        try {
            contentType = type;
        } finally {
            lock.unlock();
        }
    }

    /** Sets the verdict, once. */
    void judge(Verdict judged) {
        lock.lock();
        try {
            if (verdict == Verdict.PENDING) {
                verdict = judged;
                changed.signalAll();
            }
        } finally {
            lock.unlock();
        }
    }

    // What a listener uses.

    /** The next audio for a listener at a position, waiting until the deadline; see {@link Listener#next}. */
    Optional<Chunk> next(Listener listener, Deadline deadline) throws InterruptedException {
        lock.lock();
        try {
            while (true) {
                if (closed || !running || verdict == Verdict.UNSUITABLE) {
                    listener.stationEnded();
                    return Optional.empty();
                }
                Chunk chunk = listener.read(ring);
                if (chunk != null) {
                    return Optional.of(chunk);
                }
                if (deadline.hasPassed()) {
                    return Optional.empty();
                }
                waiter.awaitUntil(changed, deadline);
            }
        } finally {
            lock.unlock();
        }
    }

    void leave(InetAddress from, EndReason reason) {
        lock.lock();
        try {
            long now = ticker.getAsLong();
            listeners--;
            serving.computeIfPresent(from, (address, open) -> open == 1 ? null : open - 1);
            // The linger counts from here once nobody listens; until then this is not looked at.
            idleSince = now;
            history.ended(new Ending(from, reason, now));
        } finally {
            lock.unlock();
        }
    }
}
