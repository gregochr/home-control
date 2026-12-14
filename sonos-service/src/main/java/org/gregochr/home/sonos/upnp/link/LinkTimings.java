package org.gregochr.home.sonos.upnp.link;

import java.time.Duration;

/**
 * Every duration and bound the link uses, so a test can pass small ones. {@link #production()} holds the values
 * STEP-4 fixes.
 *
 * @param ssdpSends how many M-SEARCHes a round sends
 * @param ssdpInterval the time between two sends
 * @param ssdpWindow how long after the first send replies are collected
 * @param confirmTimeout the deadline of each confirming call to a speaker found by discovery
 * @param rediscoveryMin the first wait before rediscovery tries again
 * @param rediscoveryMax the longest wait between rediscovery attempts
 * @param callTimeout a SUBSCRIBE's or renewal's own limit
 * @param probeTimeout the deadline of each probe call
 * @param probePeriod how often the probe runs
 * @param reconcilePeriod how often reconciliation runs, and the period its reads are spread over
 * @param initialEventWait how long to wait for a new subscription's first NOTIFY
 * @param renewRetry the wait before a timed-out renewal is tried once more
 * @param subscribeBackoffMin the first wait before a failed SUBSCRIBE is retried
 * @param subscribeBackoffMax the longest wait between retries
 * @param renewFraction the part of the speaker's lease after which to renew
 * @param shutdownBudget how long unsubscribing at shutdown may take, in all
 * @param laneCapacity how many events a lane holds
 * @param listenerPermits how many NOTIFYs the listener handles at once
 * @param maxBodyBytes the largest NOTIFY body accepted
 * @param livenessWindow how long the probe may go without a tick before the link counts as stalled
 * @param mdnsSends how many mDNS queries a round sends
 * @param mdnsInterval the time between two sends (a responder does not repeat a record within a second)
 * @param mdnsWindow how long after the first send responses are collected
 */
public record LinkTimings(int ssdpSends, Duration ssdpInterval, Duration ssdpWindow, Duration confirmTimeout,
                          Duration rediscoveryMin, Duration rediscoveryMax, Duration callTimeout,
                          Duration probeTimeout, Duration probePeriod, Duration reconcilePeriod,
                          Duration initialEventWait, Duration renewRetry, Duration subscribeBackoffMin,
                          Duration subscribeBackoffMax, double renewFraction, Duration shutdownBudget,
                          int laneCapacity, int listenerPermits, int maxBodyBytes, Duration livenessWindow,
                          int mdnsSends, Duration mdnsInterval, Duration mdnsWindow) {

    private static final int SSDP_SENDS = 3;
    private static final int MDNS_SENDS = 3;
    private static final int LANE_CAPACITY = 16;
    private static final int PERMITS = 32;
    private static final int MAX_BODY = 256 * 1024;
    private static final double RENEW_FRACTION = 0.8;

    /**
     * The values STEP-4 fixes: SSDP sent three times 500 ms apart and collected for 3.5 s, and mDNS (STEP-4M) three
     * times 1 s apart and collected for 3.5 s; rediscovery backoff from 5 s to 5 minutes; calls of 5 s; a probe every
     * 60 s and a reconciliation every 5 minutes; a 10 s wait for the first NOTIFY and for a renewal retry; SUBSCRIBE
     * backoff from 1 s to 5 minutes; renewal at 80% of the lease; 2 s to unsubscribe at shutdown; lanes of 16, 32
     * permits and 256 KB bodies; and a liveness window of 3 minutes.
     *
     * @return the production timings
     */
    public static LinkTimings production() {
        return new LinkTimings(SSDP_SENDS, Duration.ofMillis(500), Duration.ofMillis(3500), Duration.ofSeconds(5),
            Duration.ofSeconds(5), Duration.ofMinutes(5), Duration.ofSeconds(5), Duration.ofSeconds(5),
            Duration.ofSeconds(60), Duration.ofMinutes(5), Duration.ofSeconds(10), Duration.ofSeconds(10),
            Duration.ofSeconds(1), Duration.ofMinutes(5), RENEW_FRACTION, Duration.ofSeconds(2), LANE_CAPACITY,
            PERMITS, MAX_BODY, Duration.ofMinutes(3), MDNS_SENDS, Duration.ofSeconds(1), Duration.ofMillis(3500));
    }

    /**
     * The same timings with another shutdown budget.
     *
     * @param budget the new budget
     * @return a copy
     */
    public LinkTimings withShutdownBudget(Duration budget) {
        return new LinkTimings(ssdpSends, ssdpInterval, ssdpWindow, confirmTimeout, rediscoveryMin, rediscoveryMax,
            callTimeout, probeTimeout, probePeriod, reconcilePeriod, initialEventWait, renewRetry,
            subscribeBackoffMin, subscribeBackoffMax, renewFraction, budget, laneCapacity, listenerPermits,
            maxBodyBytes, livenessWindow, mdnsSends, mdnsInterval, mdnsWindow);
    }

    /**
     * The same timings with other listener bounds.
     *
     * @param permits how many NOTIFYs are handled at once
     * @param maxBody the largest NOTIFY body accepted, in bytes
     * @return a copy
     */
    public LinkTimings withListenerBounds(int permits, int maxBody) {
        return new LinkTimings(ssdpSends, ssdpInterval, ssdpWindow, confirmTimeout, rediscoveryMin, rediscoveryMax,
            callTimeout, probeTimeout, probePeriod, reconcilePeriod, initialEventWait, renewRetry,
            subscribeBackoffMin, subscribeBackoffMax, renewFraction, shutdownBudget, laneCapacity, permits, maxBody,
            livenessWindow, mdnsSends, mdnsInterval, mdnsWindow);
    }

    /**
     * The same timings with another lane capacity.
     *
     * @param capacity how many events a lane holds
     * @return a copy
     */
    public LinkTimings withLaneCapacity(int capacity) {
        return new LinkTimings(ssdpSends, ssdpInterval, ssdpWindow, confirmTimeout, rediscoveryMin, rediscoveryMax,
            callTimeout, probeTimeout, probePeriod, reconcilePeriod, initialEventWait, renewRetry,
            subscribeBackoffMin, subscribeBackoffMax, renewFraction, shutdownBudget, capacity, listenerPermits,
            maxBodyBytes, livenessWindow, mdnsSends, mdnsInterval, mdnsWindow);
    }
}
