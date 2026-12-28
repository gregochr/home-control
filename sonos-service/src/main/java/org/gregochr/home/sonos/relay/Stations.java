package org.gregochr.home.sonos.relay;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Waiter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Makes stations and bounds them: at most {@link #MOST} pull audio at once, and a station that asks for a fifth place
 * is refused until another has stopped. Closing it stops every one of them for good. The stations' cuts are kept here
 * until they are read.
 */
public final class Stations implements AutoCloseable, RelayCuts {

    /** The most stations pulling at once. */
    public static final int MOST = 4;

    /** How long closing waits for a station's thread. */
    static final Duration STOP_WAIT = Duration.ofSeconds(2);
    /** The most cuts kept until they are read. */
    static final int CUTS_MOST = 32;

    private static final Logger LOG = LoggerFactory.getLogger(Stations.class);

    private final Upstream upstream;
    private final LongSupplier ticker;
    private final Waiter waiter;
    private final Set<Station> running = new HashSet<>();
    private final BlockingQueue<Cut> cuts = new ArrayBlockingQueue<>(CUTS_MOST);
    private final AtomicInteger dropped = new AtomicInteger();
    private final AtomicLong numbers = new AtomicLong();
    private volatile boolean closed;

    /**
     * Creates the factory.
     *
     * @param upstream how an address is opened
     * @param ticker the monotonic source
     * @param waiter the wait seam
     */
    public Stations(Upstream upstream, LongSupplier ticker, Waiter waiter) {
        this.upstream = Objects.requireNonNull(upstream, "upstream");
        this.ticker = Objects.requireNonNull(ticker, "ticker");
        this.waiter = Objects.requireNonNull(waiter, "waiter");
    }

    /**
     * Creates a station for an address. Nothing is opened until something asks for its audio.
     *
     * @param address the address
     * @return the station
     */
    public Station create(StationAddress address) {
        return new Station(numbers.incrementAndGet(), Objects.requireNonNull(address, "address"), upstream, ticker,
            waiter, this);
    }

    /** Interrupts a station's thread and waits a bounded time for it to end. */
    static void stop(Thread thread) {
        if (thread == null) {
            return;
        }
        thread.interrupt();
        try {
            if (!thread.join(STOP_WAIT)) {
                LOG.warn("A relayed station's thread did not stop in time");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    synchronized boolean claim(Station station) {
        if (closed || running.size() >= MOST) {
            return false;
        }
        running.add(station);
        return true;
    }

    /** Whether a station has a place, that is, a thread pulling its audio. */
    synchronized boolean pulls(Station station) {
        return running.contains(station);
    }

    synchronized void release(Station station) {
        running.remove(station);
    }

    /** Keeps a cut that has ended. It never waits: a full queue only counts it. */
    void offer(Cut cut) {
        if (!cuts.offer(cut)) {
            dropped.incrementAndGet();
        }
    }

    @Override
    public List<Cut> openCuts() {
        List<Station> pulling;
        synchronized (this) {
            pulling = new ArrayList<>(running);
        }
        // Not under this monitor: a station takes it while holding its own lock.
        return pulling.stream().map(station -> station.locked(station.history.cuts::current))
            .filter(Objects::nonNull).toList();
    }

    @Override
    public Taken takeCuts() {
        List<Cut> taken = new ArrayList<>();
        if (closed) {
            return new Taken(taken, 0);
        }
        cuts.drainTo(taken);
        return new Taken(taken, dropped.getAndSet(0));
    }

    @Override
    public void close() {
        List<Station> stopping;
        synchronized (this) {
            closed = true;
            stopping = new ArrayList<>(running);
        }
        stopping.forEach(Station::close);
    }
}
