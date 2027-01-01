package org.gregochr.home.sonos.state.model;

/** Ruling 5's bound: how long a source may stay lost while its player is there to ask. */
final class Bound {

    private static final long SWEEP = 300 * Oracle.SECOND;
    /** The net at the probe tick asks for what is lost and could be read; then the read. */
    static final long TICK_AND_A_READ = 66 * Oracle.SECOND;

    private static final long RETURN_SPACING = 10 * Oracle.SECOND;

    private final Oracle oracle;
    private final LongClock now;

    Bound(Oracle oracle, LongClock now) {
        this.oracle = oracle;
        this.now = now;
    }

    /**
     * A source whose subscription is live and whose player answers, but that no read or event has restored within the
     * retry waits (ruling 5): min(2^(n-1), sweep) after the n-th failure, and a little for the call itself.
     */
    String overdue(Oracle.Svc svc, int player) {
        Oracle.Source source = oracle.source(svc, player);
        if (!expected(svc, player, source)) {
            return null;
        }
        return now.nanos() - since(svc, player, source) > wait(svc, source) && !justBack(svc, player)
            ? source.name + " lost by " + source.lossWhy + ", failures=" + source.failures : null;
    }

    // ADR-0043: a player that comes back within 10 s of its last return's read is read again when those 10 s are over,
    // "so `unknown` may stand up to 10 s longer"; that read stands for the others meanwhile
    private boolean justBack(Oracle.Svc svc, int player) {
        long back = Oracle.household(svc) ? oracle.players.somebodySince() : oracle.players.answeringSince(player);
        return now.nanos() - back <= RETURN_SPACING + Oracle.SECOND;
    }

    private boolean expected(Oracle.Svc svc, int player, Oracle.Source source) {
        Verdict live = Oracle.household(svc) ? oracle.liveHousehold(svc)
            : oracle.live(new Oracle.Key(player, svc));
        // only a player there is to ask can be expected to have been asked
        boolean unanswering = Oracle.household(svc) ? oracle.players.nobodyUsable()
            : !oracle.players.usable(player);
        return live.label() == Oracle.Label.KNOWN && !unanswering && !source.heard() && source.inFlight == 0;
    }

    private long since(Oracle.Svc svc, int player, Oracle.Source source) {
        Integer owner = Oracle.household(svc) ? oracle.anchor(svc) : Integer.valueOf(player);
        long since = Math.max(source.lostNanos, Math.max(source.lastReadNanos,
            oracle.eventing ? oracle.subs.get(new Oracle.Key(owner, svc)).grantedAt : 0));
        // nothing is run while the host sleeps, and a lease the clocks jumped past is found at the next probe
        since = Math.max(since, oracle.jumpedNanos);
        if (!Oracle.household(svc)) {
            return Math.max(since, oracle.players.answeringSince(player));
        }
        // "restored by a read begun after that, from whichever player answers first": one that answers is read
        boolean back = !oracle.eventing && source.lossWhy.equals("no usable player left");
        return back ? Math.max(since, oracle.players.somebodySince()) : since;
    }

    // ADR-0045: "With eventing switched off the periodic read is the source: known from read to read, so a change is
    // told up to one sweep late." A source never yet read is the sweep's to read, not a lost one. ADR-0045 asks a
    // failed read again within the back-off only while a subscription is live. With eventing switched off there is
    // none: "the next sweep reads it there", whatever was lost and however. Ruled: a failed read "is asked again of
    // the anchor of the time, after the usual wait" (1 s doubling)
    private long wait(Oracle.Svc svc, Oracle.Source source) {
        boolean asked = oracle.eventing || Oracle.household(svc);
        // a browse that found no address had no anchor to ask, so no live subscription and no retry: "else it is
        // counted lost: the next subscription, or the net"
        if (source.lossWhy.equals("no address to browse")) {
            return TICK_AND_A_READ;
        }
        long retry = Math.min(SWEEP, Oracle.SECOND << Math.min(source.failures - 1, 9)) + 6 * Oracle.SECOND;
        // BACKLOG "Retries with no speaker to call still double the wait": with eventing off, after a time with
        // nobody to ask, the retry already waiting may be the longest one. It ends with that retry, a sweep at most
        if (!oracle.eventing && Oracle.household(svc) && source.failures > 0
                && oracle.players.somebodySince() > source.restoredNanos) {
            return SWEEP + 6 * Oracle.SECOND;
        }
        if (source.failures > 0) {
            // without eventing a retry may be waiting, which the net leaves be, or none, and the net asks
            return asked ? retry : Math.max(retry, TICK_AND_A_READ);
        }
        // ADR-0045, "A net under all of it": every source that is lost though a read could restore it now is asked
        // for at the next tick, "the same without eventing"
        return TICK_AND_A_READ;
    }
}
