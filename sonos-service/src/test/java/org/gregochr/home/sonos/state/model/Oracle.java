package org.gregochr.home.sonos.state.model;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;

/**
 * The reference model, written from ADR-0045 (its table, its bullets and the planning rulings of 2026-12-29) and
 * docs/BACKLOG.md; a few rules follow what the link is seen to do around them, each saying so. It is fed only with
 * what happens at the network and in the world, and answers, for a member of a resource, whether it must be
 * known, must be unknown, or whether the table allows either.
 */
final class Oracle {

    enum Label { KNOWN, UNKNOWN, EITHER }

    enum Svc { AV, RC, ZGT, CD }

    record Key(int player, Svc svc) {
    }

    /** A source of the table's: a player's transport or rendering, the grouping, the favourites. */
    static final class Source {
        final String name;
        /** "from a successful read or event, until ... that would have told of a change is lost". */
        long lostAt;
        long restoredAt = -1;
        long restoredNanos;
        long lostNanos;
        String doubt;
        /** When the doubt ends of itself. */
        long doubtUntil = Long.MAX_VALUE;
        String lossWhy = "never heard";
        /** Failures in a row of full reads of it (ruling 5), and when the last read of it was answered. */
        int failures;
        long lastReadNanos;
        int inFlight;

        Source(String name) {
            this.name = name;
        }

        /** When the newest answered read, or first event, that could have brought the values was asked. */
        long seenAt = -1;

        boolean readSince() {
            return Math.max(seenAt, restoredAt) > lostAt;
        }

        boolean heard() {
            return restoredAt > lostAt;
        }
    }

    /** What the service holds of a subscription, as the speaker saw it granted. */
    static final class Sub {
        String token;
        String sid;
        long leaseEnd;
        /** The clocks went past this lease: it vouches for nothing, whether or not that has been noticed. */
        boolean jumped;
        /** When it would have ended had the clocks not jumped, and whether an event arrived meanwhile. */
        long endBeforeTheJump;
        boolean toldMeanwhile;
        /** How many steps forward the wall clock had taken at the grant, and whether the host has slept since. */
        int level;
        boolean slept;
        long grantedAt;
        long grantedStamp;
        long nextSeq;
        boolean heard;
        /** The latest to arrive was dropped as old: the count alone does not say the latest state was given. */
        boolean passedOver;
        /** The clocks passed its lease while its first event was still due; and it was then renewed, still silent. */
        boolean jumpedBeforeItsFirst;
        boolean unchecked;
        boolean readOk;
        /** The speaker's start the grant was made in: a subscription does not outlive it. */
        long boot;
        /** A SUBSCRIBE afresh got nothing since: the service may have kept this grant or dropped it. */
    }

    /** One full read under way. */
    static final class Read {
        final Key key;
        final long startStamp;
        final Verdict liveAtStart;
        final long delivered;
        /** How many events the service had applied: one that arrived before the read may be applied during it. */
        long applied;
        /** Whether it is one of the link's own full reads, which the periodic sweep's are. */
        boolean periodic = true;
        /** One a household search makes, which is not the source's own. */
        boolean search;
        final Integer anchor;
        boolean failed;

        Read(Key key, long startStamp, Verdict liveAtStart, long delivered, Integer anchor) {
            this.key = key;
            this.startStamp = startStamp;
            this.liveAtStart = liveAtStart;
            this.delivered = delivered;
            this.anchor = anchor;
        }
    }

    static final long SECOND = 1_000_000_000L;
    /** Row "Sonos AVTransport": a run-out lease is not live; it is noticed by the next probe (60 s) at the latest. */
    static final long EXPIRY_NOTICED = 61 * SECOND;
    /** How long a granted subscription may send nothing before it is silent. */
    private static final long INITIAL_WAIT = 10 * SECOND;

    final LongSupplier now;
    private long stamp = 1;
    final Map<Key, Sub> subs = new HashMap<>();
    private final Map<String, Source> sources = new HashMap<>();
    final Map<Key, Long> delivered = new HashMap<>();
    final Set<Integer> offline = new java.util.HashSet<>();
    final Set<Integer> refusing = new java.util.HashSet<>();
    final Set<Integer> contacted = new java.util.HashSet<>();
    final Set<Integer> apiAnswered = new java.util.HashSet<>();
    /** What the service has been told a player is loaded with, and by what the queue was filled. */
    final Map<Integer, String> heardUri = new HashMap<>();
    final Map<Integer, String> originHeard = new HashMap<>();
    final Set<Integer> originLost = new java.util.HashSet<>();
    boolean favouritesRead;
    java.util.function.BooleanSupplier answeredTwin = () -> false;
    /** Whether the list held, the last a browse answered with, has two favourites at the station. */
    boolean twinHeld;
    /**
     * A full queue has dropped a change of the grouping, and none has been told since the queue could hold one again.
     * The link's own book of who is in the household hears it from that queue, so it may count players that have left.
     */
    boolean topologyDropped;
    /** The players of the last topology the listeners were told: the list the states count from. */
    java.util.Set<Integer> toldPlayers = java.util.Set.of();

    final Media media = new Media(this);
    final Players players;
    final Reads reads;
    private final Notifies notifies = new Notifies(this);
    private final Bound bound;

    Oracle(LongSupplier now) {
        this.now = now;
        this.players = new Players(this, now::getAsLong);
        this.reads = new Reads(this, now::getAsLong);
        this.bound = new Bound(this, now::getAsLong);
    }

    /** The players the service's grouping names now, as taken from it. */
    java.util.function.Supplier<Set<Integer>> named = Set::of;
    /** How many events of a player's source the service has applied, as taken from it. */
    java.util.function.ToLongFunction<Key> appliedEvents = key -> 0;
    /** Whether an event that has arrived waits to be applied: it may land on top of what a read ending now says. */
    java.util.function.Predicate<Key> eventsWaiting = key -> false;

    void notified(Key key, String token, String sid, long seq, World.Event event) {
        notifies.notified(key, token, sid, seq, event);
    }

    Verdict title(int player) {
        return media.title(player);
    }

    Read readStarts(Key key) {
        return reads.start(key);
    }

    void readEnds(Read read, boolean ok, World.Event said) {
        reads.ends(read, ok, said);
    }

    void answersAreIn() {
        reads.answersAreIn();
    }

    void status(int player, Boolean reachable, Boolean refuses) {
        players.status(player, reachable, refuses);
    }

    void namedNow() {
        players.namedNow();
    }

    boolean nobodyUsable() {
        return players.nobodyUsable();
    }

    void lastGone() {
        players.lastGone();
    }

    void gone(int player) {
        players.gone(player);
    }

    String overdue(Svc svc, int player) {
        return bound.overdue(svc, player);
    }

    long time() {
        return now.getAsLong();
    }

    long stamp() {
        return ++stamp;
    }

    Source source(Svc svc, int player) {
        String name = switch (svc) {
            case AV -> "av" + player;
            case RC -> "rc" + player;
            case ZGT -> "topology";
            case CD -> "favourites";
        };
        return sources.computeIfAbsent(name, Source::new);
    }

    /**
     * Which player is the anchor now: the service's own, older rule, taken as it has it. The table only says that
     * the household's two sources hang on the anchor's subscription.
     */
    java.util.function.Supplier<Integer> anchored = () -> null;

    /** The anchor's subscription, where it holds one; else whoever's was granted last and is still held. */
    Integer anchor(Svc svc) {
        Integer anchoredOn = anchored.get();
        if (!eventing) {
            return anchoredOn;
        }
        if (anchoredOn != null) {
            return anchoredOn;
        }
        Integer anchor = null;
        long latest = -1;
        for (Map.Entry<Key, Sub> entry : subs.entrySet()) {
            // a player that has left, or is offline or refusing, is nobody's anchor
            int holder = entry.getKey().player();
            if (entry.getKey().svc() == svc && entry.getValue().grantedStamp > latest && named.get().contains(holder)
                    && !offline.contains(holder) && !refusing.contains(holder)) {
                latest = entry.getValue().grantedStamp;
                anchor = entry.getKey().player();
            }
        }
        return anchor;
    }

    static boolean household(Svc svc) {
        return svc == Svc.ZGT || svc == Svc.CD;
    }

    /** A loss on a key: "on the anchor's subscription" for the two household sources. */
    void lose(Key key, String why) {
        if (household(key.svc()) && anchor(key.svc()) != null && anchor(key.svc()) != key.player()) {
            return;
        }
        lose(source(key.svc(), key.player()), why);
        if (key.svc() == Svc.AV) {
            originLost.add(key.player());
            reads.originEither.remove(key.player());
        }
    }

    /**
     * ADR-0045: an event or a read that arrives under a subscription whose lease has ended counts the loss ahead of its
     * own words ("no live subscription (a later event, a read, a browse)"): the speaker may have dropped events before
     * it. A report's look alone counts nothing.
     */
    boolean arrivedUnderAnEndedLease(Key key) {
        Integer at = household(key.svc()) ? anchor(key.svc()) : Integer.valueOf(key.player());
        Sub sub = !eventing || at == null ? null : subs.get(new Key(at, key.svc()));
        if (sub == null || now.getAsLong() <= sub.leaseEnd) {
            return false;
        }
        lose(key, "arrived under an ended lease");
        return true;
    }

    void lose(Source source, String why) {
        note.accept("model: lose " + source.name + " " + why);
        source.lostAt = stamp();
        source.lostNanos = now.getAsLong();
        source.lossWhy = why;
        source.doubt = null;
    }

    java.util.function.Consumer<String> note = text -> { };

    /** A subscription held that has sent nothing. */
    boolean silent(Svc svc, int player) {
        Integer owner = household(svc) ? anchor(svc) : Integer.valueOf(player);
        Sub sub = owner == null ? null : subs.get(new Key(owner, svc));
        return sub != null && !sub.heard;
    }

    void restore(Source source, long at) {
        if (at > source.lostAt) {
            note.accept("model: restore " + source.name);
            source.restoredAt = at;
            source.restoredNanos = now.getAsLong();
            source.doubt = null;
        }
    }

    /** False where no address of this host can be told to a speaker: "the periodic read is the source". */
    boolean eventing = true;

    /** "A subscription is live: granted, renewed in time, and not one that was granted and then sent nothing." */
    Verdict live(Key key) {
        if (!eventing) {
            return offline.contains(key.player()) || refusing.contains(key.player()) ? Verdict.UNKNOWN : Verdict.KNOWN;
        }
        Sub sub = subs.get(key);
        // offline and refusing are losses, not the end of a subscription: a new one's first event still restores
        if (sub == null) {
            return Verdict.UNKNOWN;
        }
        long time = now.getAsLong();
        if (sub.jumped) {
            return Verdict.UNKNOWN;
        }
        if (time > sub.leaseEnd) {
            return time > sub.leaseEnd + EXPIRY_NOTICED ? Verdict.UNKNOWN
                : Verdict.leaseJustOver(sub.leaseEnd);
        }
        if (!sub.heard) {
            return time > sub.grantedAt + INITIAL_WAIT ? Verdict.UNKNOWN
                : Verdict.either("granted, first event still due");
        }
        return Verdict.KNOWN;
    }

    Verdict liveHousehold(Svc svc) {
        if (!eventing) {
            return players.somebodyToRead() ? Verdict.KNOWN : Verdict.UNKNOWN;
        }
        Integer anchor = anchor(svc);
        return anchor == null ? Verdict.UNKNOWN : live(new Key(anchor, svc));
    }

    /**
     * docs/BACKLOG.md, "A silent subscription renewed before its first-event check is held as live": until its first
     * event or the next SUBSCRIBE, either may be said.
     */
    private boolean heldUnchecked(Svc svc, int player) {
        Integer owner = household(svc) ? anchor(svc) : Integer.valueOf(player);
        Sub sub = owner == null ? null : subs.get(new Key(owner, svc));
        return sub != null && sub.unchecked && !sub.heard && !offline.contains(owner) && !refusing.contains(owner);
    }

    /** What the table says of a source now. */
    Verdict of(Svc svc, int player) {
        if (heldUnchecked(svc, player)) {
            return Verdict.either("BACKLOG silent subscription renewed before its first-event check");
        }
        Verdict live = household(svc) ? liveHousehold(svc) : live(new Key(player, svc));
        Source source = source(svc, player);
        if (live.label() == Label.UNKNOWN) {
            return Verdict.UNKNOWN;
        }
        if (source.doubt != null && now.getAsLong() <= source.doubtUntil) {
            return Verdict.either(source.doubt);
        }
        if (!source.heard()) {
            return Verdict.UNKNOWN;
        }
        return live;
    }

    // ---- subscriptions -------------------------------------------------------

    /** When the clocks last went past every lease. */
    long jumpedNanos;

    /**
     * Every lease held has ended. "A run-out lease is not live; it is noticed by the next probe (60 s) at the latest",
     * and an event applied after it restores nothing.
     */
    void clocksJumped() {
        clocksJumped(Long.MAX_VALUE);
    }

    /** The wall clock went on by this much: the leases with no more than that left have ended. */
    void clocksJumped(long by) {
        jumpedNanos = now.getAsLong();
        // all have ended, and are noticed from now: the probe could not run while the host slept
        subs.values().stream().filter(sub -> by == Long.MAX_VALUE || sub.leaseEnd - jumpedNanos <= by).forEach(sub -> {
            if (!sub.jumped) {
                sub.endBeforeTheJump = sub.leaseEnd;
                sub.toldMeanwhile = false;
            }
            sub.jumpedBeforeItsFirst |= !sub.heard
                && jumpedNanos - sub.grantedAt <= INITIAL_WAIT + Loop.PAST_A_LEASE.toNanos();
            sub.leaseEnd = jumpedNanos - 1;
            // what was stood by before may stay until a probe (Claims); nothing read or heard since vouches
            sub.jumped = true;
        });
    }

    /**
     * The wall clock is put back: a lease not yet run out holds again. An event applied meanwhile may have cost a
     * loss, which a probe's time is allowed to make good.
     */
    /** How many steps the wall clock is ahead: one step back revives only what was granted since it was taken. */
    private int wallSteps;

    void wallStepped() {
        wallSteps++;
    }

    /** A sleeping host: the other clock has passed the leases too, so no step back revives them. */
    void slept() {
        subs.values().forEach(sub -> sub.slept = true);
    }

    /** How often the clock has been put back, and when last. */
    int putBacks;
    long putBackNanos;

    void clocksPutBack() {
        putBacks++;
        putBackNanos = now.getAsLong();
        wallSteps = Math.max(0, wallSteps - 1);
        subs.forEach((key, sub) -> {
            if (!sub.jumped || sub.slept || sub.level < wallSteps) {
                return;
            }
            sub.jumped = false;
            sub.leaseEnd = sub.endBeforeTheJump;
            if (sub.toldMeanwhile) {
                Source source = source(key.svc(), key.player());
                source.doubt = "an event arrived while the wall clock was put forward";
                source.doubtUntil = now.getAsLong() + EXPIRY_NOTICED;
            }
        });
    }

    /** A SUBSCRIBE's grant has reached the service. */
    void granted(Key key, String token, String sid, long leaseSeconds, long sentAt) {
        Sub sub = new Sub();
        sub.token = token;
        sub.sid = sid;
        sub.grantedAt = now.getAsLong();
        sub.level = wallSteps;
        sub.leaseEnd = sentAt + leaseSeconds * SECOND;
        subs.put(key, sub);
        sub.grantedStamp = stamp();
        lose(key, "new subscription");
        notifies.replay(sid);
    }

    /** A renewal's grant: rulings 1 (in time, same SID: no loss) and the table's "after the expiry", "a new SID". */
    void renewed(Key key, String oldSid, String sid, long leaseSeconds, long sentAt) {
        Sub sub = subs.get(key);
        if (sub == null || !sub.sid.equals(oldSid)) {
            return;
        }
        boolean late = now.getAsLong() > sub.leaseEnd;
        sub.jumped = false;
        sub.level = wallSteps;
        sub.slept = false;
        sub.leaseEnd = sentAt + leaseSeconds * SECOND;
        if (late) {
            lose(key, "renewed after the lease's end");
        }
        // a new SID has its own first-event check
        sub.unchecked = sub.jumpedBeforeItsFirst && !sub.heard && sid.equals(oldSid);
        if (!sid.equals(oldSid)) {
            sub.sid = sid;
            sub.nextSeq = 0;
            sub.heard = false;
            sub.grantedAt = now.getAsLong();
            lose(key, "new SID");
            notifies.replay(sid);
        }
    }

    /** A SUBSCRIBE afresh is on its way: a grant held until now is lost. */
    void subscribing(Key key) {
        ended(key, "subscribes afresh");
    }

    /** The service gave a grant up again. */
    void unsubscribed(Key key, String sid) {
        Sub held = subs.get(key);
        if (held != null && held.sid.equals(sid)) {
            ended(key, "unsubscribed");
        }
    }

    /** The subscription is no more: renewal given up, unsubscribed, or dropped with the player. */
    void ended(Key key, String why) {
        if (subs.containsKey(key)) {
            lose(key, why);
            subs.remove(key);
        }
    }
}
