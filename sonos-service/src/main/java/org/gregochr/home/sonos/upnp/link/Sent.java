package org.gregochr.home.sonos.upnp.link;

import java.time.Duration;
import java.util.function.Supplier;

/**
 * A speaker's answer to a SUBSCRIBE or renewal, with the moment the request was sent: the lease is counted from then.
 *
 * @param start the moment the request was sent, on both clocks
 * @param result the answer
 */
record Sent(Lease.Start start, GenaResult result) {

    /**
     * Reads both clocks, then makes the call.
     *
     * @param clocks the link's wall clock and ticker
     * @param call the SUBSCRIBE or renewal
     * @return the answer with the moment before the call
     */
    static Sent of(LinkClocks clocks, Supplier<GenaResult> call) {
        Lease.Start start = Lease.Start.now(clocks);
        return new Sent(start, call.get());
    }

    /**
     * The lease the speaker granted, counted from when the request was sent.
     *
     * @param length how long the speaker granted
     * @return the lease
     */
    Lease lease(Duration length) {
        return start.lasting(length);
    }
}
