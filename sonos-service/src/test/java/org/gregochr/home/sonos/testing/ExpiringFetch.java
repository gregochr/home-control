package org.gregochr.home.sonos.testing;

import java.net.InetAddress;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.device.OutsideTarget;
import org.gregochr.home.sonos.upnp.OutsideArtFetcher;

/**
 * A fetch on a waiter thread whose deadline a test expires at a moment it chooses: the deadline is on a manual
 * ticker and is a long way off until {@link #expire()}, so nothing depends on how fast the exchange reaches any
 * step. The test starts the fetch, waits (with the test patience) for the step it wants to be in, expires the
 * deadline, and takes the result.
 */
public final class ExpiringFetch {

    private static final Duration FAR = Duration.ofHours(1);

    private final ManualTicker ticker = new ManualTicker();
    private final AtomicReference<ArtResult> result = new AtomicReference<>();
    private final Thread waiter;

    /**
     * Starts the fetch.
     *
     * @param fetcher the fetcher
     * @param target what to fetch
     * @param pinned the address to connect to
     */
    public ExpiringFetch(OutsideArtFetcher fetcher, OutsideTarget target, InetAddress pinned) {
        Deadline deadline = Deadline.after(ticker, FAR);
        this.waiter = new Thread(() -> result.set(Fetches.result(fetcher.fetch(target, pinned, deadline))),
            "expiring-fetch");
        waiter.start();
    }

    /** Lets the deadline pass: the ticker moves beyond it. */
    public void expire() {
        ticker.advance(FAR.plusSeconds(1));
    }

    /**
     * Interrupts the thread that is waiting for the fetch.
     */
    public void interrupt() {
        waiter.interrupt();
    }

    /**
     * Waits for the fetch to end, for the test patience, and returns what it came to.
     *
     * @return the result
     * @throws InterruptedException if the test thread is interrupted
     */
    public ArtResult result() throws InterruptedException {
        waiter.join(TestPatience.NETWORK.toMillis());
        if (waiter.isAlive()) {
            throw new AssertionError("The fetch did not end within the test patience");
        }
        return result.get();
    }
}
