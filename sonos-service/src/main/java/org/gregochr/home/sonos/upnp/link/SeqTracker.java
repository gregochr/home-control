package org.gregochr.home.sonos.upnp.link;

/**
 * Tracks the {@code SEQ} of one SID (PLAN 5.7). The first event of a new SID with SEQ 0 is the starting state. After
 * that {@code SEQ = last + 1} is applied (4294967295 is followed by 1, as UPnP wraps), a {@code SEQ} at or below the
 * last is old or a duplicate and dropped, and anything above is a gap: the event's content is discarded, the last
 * is moved up to it, and the caller schedules a full read. A first event above 0 is a gap too.
 *
 * <p>Not thread-safe: a lane processes one event at a time.
 */
final class SeqTracker {

    /** What to do with an event. */
    enum Verdict {
        /** Process the event. */
        APPLY,
        /** Drop it: old or a duplicate. */
        DROP,
        /** Discard it and read in full. */
        GAP
    }

    private static final long WRAP_AFTER = 4_294_967_295L;

    private boolean started;
    private long last;

    Verdict accept(long seq) {
        if (!started) {
            started = true;
            last = seq;
            return seq == 0 ? Verdict.APPLY : Verdict.GAP;
        }
        long expected = last == WRAP_AFTER ? 1 : last + 1;
        if (seq == expected) {
            last = seq;
            return Verdict.APPLY;
        }
        if (seq <= last) {
            return Verdict.DROP;
        }
        last = seq;
        return Verdict.GAP;
    }
}
