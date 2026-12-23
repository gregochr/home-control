package org.gregochr.home.sonos.relay;

import java.net.InetAddress;
import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Waiter;

/**
 * Stations on a manual ticker over a scripted upstream. The station's own thread waits by moving the ticker, so a
 * reconnect delay takes no real time and is exact; any other thread waits for a signal in real millisecond slices.
 */
final class Rig implements AutoCloseable {

    static final InetAddress SPEAKER = InetAddress.getLoopbackAddress();
    static final StationAddress ADDRESS = new StationAddress("https://station.example.com/live?token=sEcReT");

    /** Whether the station's own thread waits in real time, so that its delays never end by themselves. */
    volatile boolean holdDelays;
    /**
     * Whether any other thread waits for a signal and nothing else, so that a signal that is not sent is seen: such a
     * wait never ends on a deadline.
     */
    volatile boolean signalsOnly;
    /** The waits for a signal alone that have begun. */
    final Semaphore signalWaits = new Semaphore(0);
    /** The tick of the latest deadline a thread other than the station's own waited for. */
    volatile long waitingUntil;
    final ManualTicker ticker;
    final ScriptedUpstream upstream;
    final Stations stations;

    Rig() {
        this(new ManualTicker());
    }

    Rig(ManualTicker ticker) {
        this.ticker = ticker;
        this.upstream = new ScriptedUpstream(ticker);
        this.stations = new Stations(upstream, ticker, waiter());
    }

    Station station() {
        return stations.create(ADDRESS);
    }

    Deadline soon() {
        return Deadline.after(ticker, Duration.ofSeconds(1));
    }

    /** Reads exactly this much from a listener, waiting for the station to deliver it. */
    byte[] read(Listener listener, int count) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        Deadline patience = Deadline.after(org.gregochr.home.platform.core.time.Ticker.system(),
            TestPatience.NETWORK);
        try {
            while (out.size() < count) {
                listener.next(Deadline.after(ticker, Duration.ZERO))
                    .ifPresent(chunk -> out.writeBytes(chunk.audio()));
                if (patience.hasPassed() || listener.ended()) {
                    throw new AssertionError("Only " + out.size() + " of " + count + " bytes came");
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return out.toByteArray();
    }

    void awaitStopped(Station station) {
        Eventually.await("the station's thread to stop", () -> !stations.pulls(station));
    }

    private Waiter waiter() {
        return (Condition condition, Deadline deadline) -> {
            if ("relay-station".equals(Thread.currentThread().getName()) && !holdDelays) {
                if (!deadline.hasPassed()) {
                    ticker.advance(deadline.remaining());
                }
                return false;
            }
            waitingUntil = deadline.tick();
            if (signalsOnly) {
                // The lock is held until the wait begins, so no signal can be missed after this.
                signalWaits.release();
                condition.await();
                return true;
            }
            condition.await(1, TimeUnit.MILLISECONDS);
            return !deadline.hasPassed();
        };
    }

    @Override
    public void close() {
        stations.close();
    }
}
