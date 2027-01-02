package org.gregochr.home.sonos.state.model;

/**
 * A verdict with the reason it is "either", so that ambiguous cases can be counted by kind. {@code ended}: for a lease
 * that has just run out, when it did; a report made since must name the loss.
 */
record Verdict(Oracle.Label label, String why, long ended) {

    static final Verdict KNOWN = new Verdict(Oracle.Label.KNOWN, "", Long.MAX_VALUE);
    static final Verdict UNKNOWN = new Verdict(Oracle.Label.UNKNOWN, "", Long.MAX_VALUE);

    static Verdict either(String why) {
        return new Verdict(Oracle.Label.EITHER, why, Long.MAX_VALUE);
    }

    static Verdict leaseJustOver(long ended) {
        return new Verdict(Oracle.Label.EITHER, "lease just run out, not yet noticed", ended);
    }

    /** "A member worked out from several sources is known only when all of them are." */
    Verdict and(Verdict other) {
        if (label == Oracle.Label.UNKNOWN || other.label == Oracle.Label.UNKNOWN) {
            return UNKNOWN;
        }
        if (other.label != Oracle.Label.EITHER) {
            return label == Oracle.Label.EITHER ? this : other;
        }
        // of two doubts the one that binds: the lease that ended first
        return label == Oracle.Label.EITHER && ended <= other.ended ? this : other;
    }
}
