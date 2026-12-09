package org.gregochr.home.sonos.upnp.link;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.function.LongSupplier;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;

/**
 * When a speaker's subscription lease ends, kept on both clocks (ADR-0025). The speaker counts the lease in real
 * time, including time the host spent suspended; the monotonic ticker (CLOCK_MONOTONIC) stops during a suspend, and
 * the wall clock does not. So the lease counts as ended when <em>either</em> has passed it: a wall-clock step
 * forwards, or a suspend, ends it early (a harmless resubscribe), and a wall-clock step backwards cannot keep a
 * lapsed lease alive, because the ticker has passed it.
 *
 * @param monotonic the end on the monotonic ticker
 * @param wall the end on the wall clock
 */
record Lease(Deadline monotonic, Instant wall) {

    /**
     * Checks both parts.
     *
     * @throws NullPointerException if either is null
     */
    Lease {
        Objects.requireNonNull(monotonic, "monotonic");
        Objects.requireNonNull(wall, "wall");
    }

    /**
     * The moment a SUBSCRIBE or renewal was sent, on both clocks. The speaker starts counting its lease when it
     * answers, so a lease measured from the moment the response is processed would end late by the time the call took.
     *
     * @param ticker the monotonic source
     * @param tick its reading when the request was sent
     * @param wall the wall clock when the request was sent
     */
    record Start(LongSupplier ticker, long tick, Instant wall) {

        /**
         * Takes both readings now, back to back.
         *
         * @param clocks the link's wall clock and ticker
         * @return the moment
         */
        static Start now(LinkClocks clocks) {
            return new Start(clocks.ticker(), clocks.ticker().getAsLong(), clocks.clock().instant());
        }

        /**
         * The lease the speaker granted, counted from this moment.
         *
         * @param length how long the speaker granted
         * @return the lease
         */
        Lease lasting(Duration length) {
            return new Lease(Deadline.at(ticker, tick + Ticker.nanos(length)), wall.plus(length));
        }
    }

    /**
     * Whether the lease has ended on either clock: no time is left, so a lease ending exactly now has ended.
     *
     * @param clocks the link's wall clock and ticker
     * @return true if the ticker or the wall clock has reached the end
     */
    boolean ended(LinkClocks clocks) {
        return monotonic.hasPassed() || !wall.isAfter(clocks.clock().instant());
    }

    @Override
    public String toString() {
        return "Lease[wall=" + wall + "]";
    }
}
