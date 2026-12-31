package org.gregochr.home.sonos.state.model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;

import org.gregochr.home.sonos.upnp.link.LinkTimings;

/**
 * The reference model, written from the table of ADR-0045 (and the planning rulings of 2026-12-29), not from the
 * code. It is fed only with what happens at the network and in the world, and answers, for a member of a resource,
 * whether it must be known, must be unknown, or whether the table allows either.
 */
final class Oracle {

    enum Label { KNOWN, UNKNOWN, EITHER }

    /** A verdict with the reason it is "either", so that ambiguous cases can be counted by kind. */
    record Verdict(Label label, String why) {

        static final Verdict KNOWN = new Verdict(Label.KNOWN, "");
        static final Verdict UNKNOWN = new Verdict(Label.UNKNOWN, "");

        static Verdict either(String why) {
            return new Verdict(Label.EITHER, why);
        }

        /** "A member worked out from several sources is known only when all of them are." */
        Verdict and(Verdict other) {
            if (label == Label.UNKNOWN || other.label == Label.UNKNOWN) {
                return UNKNOWN;
            }
            return label == Label.EITHER ? this : other;
        }
    }

    enum Svc { AV, RC, ZGT, CD }

    record Key(int player, Svc svc) {
    }

    /** A source of the table's: a player's transport or rendering, the grouping, the favourites. */
    static final class Source {
        final String name;
        /** "from a successful read or event, until ... that would have told of a change is lost". */
        long lostAt;
        long restoredAt = -1;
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

        boolean heard() {
            return restoredAt > lostAt;
        }
    }

    /** What the service holds of a subscription, as the speaker saw it granted. */
    static final class Sub {
        String token;
        String sid;
        long leaseEnd;
        long grantedAt;
        long grantedStamp;
        long nextSeq;
        boolean heard;
        boolean readOk;
        /** A SUBSCRIBE afresh got nothing since: the service may have kept this grant or dropped it. */
    }

    /** One full read under way. */
    static final class Read {
        final Key key;
        final long startStamp;
        final Verdict liveAtStart;
        final long delivered;
        /** Whether it is one of the link's own full reads, which the periodic sweep's are. */
        boolean periodic = true;
        final Integer anchor;
        boolean failed;

        private Read(Key key, long startStamp, Verdict liveAtStart, long delivered, Integer anchor) {
            this.key = key;
            this.startStamp = startStamp;
            this.liveAtStart = liveAtStart;
            this.delivered = delivered;
            this.anchor = anchor;
        }
    }

    private static final long SECOND = 1_000_000_000L;
    /** Row "Sonos AVTransport": a run-out lease is not live; it is noticed by the next probe (60 s) at the latest. */
    private static final long EXPIRY_NOTICED = 61 * SECOND;
    /** How long a granted subscription may send nothing before it is silent. */
    private static final long INITIAL_WAIT = 10 * SECOND;
    private static final long SWEEP = 300 * SECOND;

    private final LongSupplier now;
    private long stamp = 1;
    final Map<Key, Sub> subs = new HashMap<>();
    private final Map<String, Source> sources = new HashMap<>();
    private final Map<Key, Long> delivered = new HashMap<>();
    /** NOTIFYs that reached the service before the grant of their SID did. */
    private final Map<String, List<Runnable>> early = new HashMap<>();
    final Set<Integer> offline = new java.util.HashSet<>();
    final Set<Integer> refusing = new java.util.HashSet<>();
    final Set<Integer> contacted = new java.util.HashSet<>();
    final Set<Integer> apiAnswered = new java.util.HashSet<>();
    /** What the service has been told a player is loaded with, and by what the queue was filled. */
    final Map<Integer, String> heardUri = new HashMap<>();
    final Map<Integer, String> originHeard = new HashMap<>();
    /** The address each player was first heard with, and who has been heard with another one since. */
    private final Map<Integer, String> firstHeard = new HashMap<>();
    private final Set<Integer> movedOn = new java.util.HashSet<>();
    /** The addresses something was found already loaded with, while any player is still heard with one. */
    private final Set<String> foundLoaded = new java.util.HashSet<>();
    final Set<Integer> originLost = new java.util.HashSet<>();
    /**
     * A NOTIFY named the queue's source while its player was not usable, and the player was usable once the NOTIFY had
     * been dealt with: the table asks "as an event is applied", which falls between the two and is not seen here.
     */
    final Set<Integer> originRaced = new java.util.HashSet<>();
    private final Set<Integer> namedWhileUnusable = new java.util.HashSet<>();
    boolean favouritesRead;
    /**
     * A full queue has dropped a change of the grouping, and none has been told since the queue could hold one again.
     * The link's own book of who is in the household hears it from that queue, so it may count players that have left.
     */
    boolean topologyDropped;

    Oracle(LongSupplier now) {
        this.now = now;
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
            if (entry.getKey().svc() == svc && entry.getValue().grantedStamp > latest) {
                latest = entry.getValue().grantedStamp;
                anchor = entry.getKey().player();
            }
        }
        return anchor;
    }

    private boolean household(Svc svc) {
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
            originRaced.remove(key.player());
        }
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

    private void restore(Source source, long at) {
        if (at > source.lostAt) {
            note.accept("model: restore " + source.name);
            source.restoredAt = at;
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
        if (time > sub.leaseEnd) {
            return time > sub.leaseEnd + EXPIRY_NOTICED ? Verdict.UNKNOWN
                : Verdict.either("lease just run out, not yet noticed");
        }
        if (!sub.heard) {
            return time > sub.grantedAt + INITIAL_WAIT ? Verdict.UNKNOWN
                : Verdict.either("granted, first event still due");
        }
        return Verdict.KNOWN;
    }

    private Verdict liveHousehold(Svc svc) {
        if (!eventing) {
            return somebodyToRead() ? Verdict.KNOWN : Verdict.UNKNOWN;
        }
        Integer anchor = anchor(svc);
        return anchor == null ? Verdict.UNKNOWN : live(new Key(anchor, svc));
    }

    /** What the table says of a source now. */
    Verdict of(Svc svc, int player) {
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

    /** The subscriptions whose last SUBSCRIBE was refused and which have had no grant since. */
    final Set<Key> refusedSubscribe = new java.util.HashSet<>();

    /** A SUBSCRIBE's grant has reached the service. */
    void granted(Key key, String token, String sid, long leaseSeconds, long sentAt) {
        Sub sub = new Sub();
        sub.token = token;
        sub.sid = sid;
        sub.grantedAt = now.getAsLong();
        sub.leaseEnd = sentAt + leaseSeconds * SECOND;
        subs.put(key, sub);
        sub.grantedStamp = stamp();
        refusedSubscribe.remove(key);
        lose(key, "new subscription");
        replay(sid);
    }

    /** A renewal's grant: rulings 1 (in time, same SID: no loss) and the table's "after the expiry", "a new SID". */
    void renewed(Key key, String oldSid, String sid, long leaseSeconds, long sentAt) {
        Sub sub = subs.get(key);
        if (sub == null || !sub.sid.equals(oldSid)) {
            return;
        }
        boolean late = now.getAsLong() > sub.leaseEnd;
        sub.leaseEnd = sentAt + leaseSeconds * SECOND;
        if (late) {
            lose(key, "renewed after the lease's end");
        }
        if (!sid.equals(oldSid)) {
            sub.sid = sid;
            sub.nextSeq = 0;
            sub.heard = false;
            sub.grantedAt = now.getAsLong();
            lose(key, "new SID");
            replay(sid);
        }
    }

    private void replay(String sid) {
        List<Runnable> waiting = early.remove(sid);
        if (waiting != null) {
            waiting.forEach(Runnable::run);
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

    /** A NOTIFY reached the service's listener. */
    void notified(Key key, String token, String sid, long seq, World.Event event) {
        Sub sub = subs.get(key);
        if (sub == null || !sub.token.equals(token)) {
            early.computeIfAbsent(sid, s -> new ArrayList<>()).add(() -> notified(key, token, sid, seq, event));
            return;
        }
        if (!sub.sid.equals(sid)) {
            early.computeIfAbsent(sid, s -> new ArrayList<>()).add(() -> notified(key, token, sid, seq, event));
            return;
        }
        sub.heard = true;
        // the count goes from its last number on to 1; "a wrap, a duplicate or an old one is none" of a gap
        long expected = sub.nextSeq == 1L << 32 ? 1 : sub.nextSeq;
        boolean gap = seq != expected;
        long ahead = seq - (sub.nextSeq - 1) & (1L << 32) - 1;
        if (gap && (ahead == 0 || ahead >= 1L << 31)) {
            return;
        }
        sub.nextSeq = seq + 1;
        delivered.merge(key, 1L, Long::sum);
        if (gap || event.garbled()) {
            lose(key, gap ? "SEQ gap" : "unreadable NOTIFY");
            return;
        }
        if (key.svc() == Svc.AV) {
            // ADR-0045: any event of a player that is not usable gives its values and vouches for nothing, the
            // queue's source included: that waits for the next event a usable player names it by
            if (usable(key.player())) {
                loaded(key.player(), event);
            } else {
                if (event.uri() != null) {
                    heard(key.player(), event.uri(), event.enqueued());
                }
                if (event.enqueued() != null) {
                    namedWhileUnusable.add(key.player());
                    // its value is taken all the same, and nothing is vouched for by it
                    if (originHeard.put(key.player(), event.enqueued()) == null) {
                        originLost.add(key.player());
                    }
                }
            }
        }
        // "the first event of a new subscription (SEQ 0) that arrived after the loss; not an ordinary event"
        // a first event of a player that is not usable gives its values and restores nothing
        if (seq == 0 && (key.svc() == Svc.AV || key.svc() == Svc.RC) && live(key).label() == Label.KNOWN
            && usable(key.player())) {
            restore(source(key.svc(), key.player()), stamp());
        }
    }

    /**
     * API.md: "streamTitle for a station or stream that was already loaded when the service started" is unknown:
     * whether this service started it is not known. It has stopped, and its next start is seen, once nobody has it.
     */
    private void heard(int player, String uri, String enqueued) {
        // a queue says what it is only with what it was filled from: until then nothing is yet known to be loaded
        String first = firstHeard.get(player);
        if (first == null) {
            if (!uri.startsWith("x-rincon-queue:") || enqueued != null) {
                firstHeard.put(player, uri);
                foundLoaded.add(uri);
            }
        } else if (!first.equals(uri)) {
            movedOn.add(player);
        }
        heardUri.put(player, uri);
        foundLoaded.removeIf(key -> !heardUri.containsValue(key));
    }

    /** Whether the title of the stream this player is loaded with is known, as far as the run's start goes. */
    Verdict title(int player) {
        String uri = heardUri.get(player);
        if (!foundLoaded.contains(uri)) {
            return Verdict.KNOWN;
        }
        return !movedOn.contains(player) && uri.equals(firstHeard.get(player)) ? Verdict.UNKNOWN
            : Verdict.either("another player was found loaded with the stream");
    }

    /** What an event or a read says a player is loaded with. */
    private void loaded(int player, World.Event event) {
        if (event.uri() != null) {
            heard(player, event.uri(), event.enqueued());
        }
        if (event.enqueued() != null) {
            originHeard.put(player, event.enqueued());
            originLost.remove(player);
            originRaced.remove(player);
        }
    }

    // ---- reads ---------------------------------------------------------------

    Read readStarts(Key key) {
        Source source = source(key.svc(), key.player());
        source.inFlight++;
        Verdict live = household(key.svc()) ? liveHousehold(key.svc()) : live(key);
        return new Read(key, stamp(), live, delivered.getOrDefault(key, 0L), anchor(key.svc()));
    }

    /**
     * The read is answered. "A successful read begun after the loss, with the subscription live before and after it."
     * A failed read of the topology or the favourites is itself a loss.
     */
    void readEnds(Read read, boolean ok, World.Event said) {
        Source source = source(read.key.svc(), read.key.player());
        source.inFlight--;
        source.lastReadNanos = now.getAsLong();
        note.accept("model: read end " + source.name + " ok=" + ok + " atStart=" + read.liveAtStart.label()
            + " offline=" + offline + (household(read.key.svc()) ? " asked=p" + read.key.player() + " anchor=p"
                + anchor(read.key.svc()) : ""));
        if (!ok) {
            source.failures++;
            if (household(read.key.svc())) {
                // ruled: "A FAILED read of a household source is a loss, always, whoever was asked and whatever
                // became of them" with eventing off. With it on, "another player's failed read says nothing once a
                // new anchor's own live subscription tells it", and its own first read has succeeded
                if (!(eventing && toldElsewhere(read.key))) {
                    lose(source, "read failed");
                }
            }
            return;
        }
        // ruled: "A successful topology read that isn't the source's own ... need not restore", but the source's
        // own stays due within its bound, so what is owed is left as it was
        boolean another = !eventing && read.key.svc() == Svc.ZGT && !read.periodic;
        if (!another) {
            source.failures = 0;
        }
        Sub own = subs.get(read.key);
        if (household(read.key.svc()) && own != null) {
            own.readOk = true;
        }
        if (read.key.svc() == Svc.CD) {
            favouritesRead = true;
        }
        boolean overtaken = !household(read.key.svc()) && delivered.getOrDefault(read.key, 0L) != read.delivered;
        if (overtaken) {
            if (!source.heard()) {
                source.doubt = "read overtaken by an event";
                source.doubtUntil = Long.MAX_VALUE;
            }
            return;
        }
        if (read.key.svc() == Svc.AV) {
            loaded(read.key.player(), said);
        }
        Verdict after = household(read.key.svc()) ? liveHousehold(read.key.svc()) : live(read.key);
        // ADR-0045: "With eventing switched off the periodic read is the source". Whether another successful read
        // of the grouping restores it, the table's own "a read begun after the loss" and that sentence differ on
        if (!eventing && read.key.svc() == Svc.ZGT && !read.periodic) {
            if (!source.heard()) {
                source.doubt = "a read that is not the periodic one";
                source.doubtUntil = Long.MAX_VALUE;
            }
            return;
        }
        // "no read of the grouping restores it while that lasts"
        if (household(read.key.svc()) && !somebodyToRead()) {
            return;
        }
        // no subscription to be live: "restored by a read begun after that", whatever was thought of the player
        if (!eventing) {
            restoreIfUsable(source, read);
            return;
        }
        // the grouping and the favourites are "as AVTransport, on the anchor's subscription", which is lost when the
        // anchor is "offline, refusing, asleep or gone": a read from another player then has no live subscription
        Integer told = household(read.key.svc()) ? anchor(read.key.svc()) : null;
        if (told != null && (offline.contains(told) || refusing.contains(told))) {
            return;
        }
        if (read.liveAtStart.label() == Label.KNOWN && after.label() == Label.KNOWN
            && (!household(read.key.svc()) || !eventing
                || java.util.Objects.equals(read.anchor, anchor(read.key.svc())))) {
            restoreIfUsable(source, read);
        } else if (!source.heard() && read.liveAtStart.label() != Label.UNKNOWN
            && after.label() != Label.UNKNOWN) {
            source.doubt = "read while the subscription was not yet sure";
            // no longer than the wait for the grant's first event: by then it has spoken or is silent
            Integer owner = household(read.key.svc()) ? anchor(read.key.svc()) : Integer.valueOf(read.key.player());
            Sub waited = owner == null ? null : subs.get(new Key(owner, read.key.svc()));
            source.doubtUntil = (waited == null ? now.getAsLong() : waited.grantedAt)
                + LinkTimings.production().initialEventWait().toNanos();
        }
    }

    // "with events on or off, a read restores a player's own source only if the player is usable once the answers
    // are in". A read ends here before the service has taken its answers in: one of a player said unusable waits for
    // the answers, which make it usable (a status told) or do not (the step ends).
    private void restoreIfUsable(Source source, Read read) {
        if (household(read.key.svc()) || usable(read.key.player())) {
            restore(source, read.startStamp);
        } else {
            waiting.add(new Waiting(source, read.key.player(), read.startStamp));
        }
    }

    private record Waiting(Source source, int player, long startStamp) {
    }

    private final List<Waiting> waiting = new ArrayList<>();

    private boolean usable(int player) {
        // one that left the grouping is "asleep or gone" until a check of it has been answered, whatever a read of it
        // answers meanwhile
        return !offline.contains(player) && !refusing.contains(player)
            && !(departed.contains(player) && !contacted.contains(player));
    }

    /** The answers of every read ended so far are in. */
    void answersAreIn() {
        waiting.forEach(read -> {
            if (usable(read.player())) {
                restore(read.source(), read.startStamp());
            }
        });
        waiting.clear();
        namedWhileUnusable.stream().filter(this::usable).forEach(originRaced::add);
        // a lane holds its events while a full read of the player is out: those are not yet applied
        namedWhileUnusable.removeIf(player -> usable(player) || source(Svc.AV, player).inFlight == 0
            && !offline.contains(player));
    }

    // ---- players -------------------------------------------------------------

    /**
     * What the service now holds of a player's health. Which calls count is the service's own, older rule and no part
     * of the table, so it is taken as told; the table's part is what being offline or refusing loses.
     */
    void status(int player, Boolean reachable, Boolean refuses) {
        boolean somebody = !nobodyUsable();
        lastGone();
        boolean settled = false;
        if (reachable != null) {
            settled = contacted.add(player);
            departed.remove(player);
            if (reachable) {
                if (settled || offline.contains(player)) {
                    answeringSince.put(player, now.getAsLong());
                }
                offline.remove(player);
            } else if (offline.add(player)) {
                silenced(player, "offline");
            }
        }
        // the service forgets a speaker that drops out of a topology, and says so by saying nothing of it: what it
        // had said of it goes too, and one named again is one not yet checked
        if (reachable == null) {
            contacted.remove(player);
            offline.remove(player);
        }
        if (refuses == null) {
            apiAnswered.remove(player);
            refusing.remove(player);
        } else {
            apiAnswered.add(player);
            if (!refuses) {
                refusing.remove(player);
            } else if (refusing.add(player)) {
                silenced(player, "refusing");
            }
        }
        lastGone();
        if (usable(player) && waiting.stream().anyMatch(read -> read.player() == player)) {
            List<Waiting> mine = waiting.stream().filter(read -> read.player() == player).toList();
            waiting.removeAll(mine);
            mine.forEach(read -> restore(read.source(), read.startStamp()));
        }
        if (!somebody && !nobodyUsable()) {
            somebodySince = now.getAsLong();
        }
    }

    /** Since when each player has last been there to ask: nothing is overdue for the time it was not. */
    private final Map<Integer, Long> answeringSince = new HashMap<>();

    /** Whom the service's topology named at its last publication. */
    private Set<Integer> namedBefore = Set.of();

    /** A player the topology names afresh is there to ask from now: nothing of it is overdue for the time before. */
    void namedNow() {
        Set<Integer> current = named.get();
        current.stream().filter(p -> !namedBefore.contains(p)).forEach(p -> answeringSince.put(p, now.getAsLong()));
        namedBefore = current;
    }

    /** When there was last somebody to ask again after nobody. */
    private long somebodySince;

    /** Players that have left the topology, until they answer again. */
    private final Set<Integer> departed = new java.util.HashSet<>();

    /** "No usable player left (offline, asleep, refusing, gone)". One never tried is none of these. */
    boolean nobodyUsable() {
        for (int p = 1; p <= World.PLAYERS; p++) {
            // one never yet reached is not usable either: it is the last that was, going, that loses the household
            if (contacted.contains(p) && !offline.contains(p) && !refusing.contains(p) && !departed.contains(p)) {
                return false;
            }
        }
        return true;
    }

    /**
     * "Somebody to read from: a player that is usable, or one not yet checked. When the last of them goes (offline,
     * asleep, refusing, gone, or found never to have been there) the grouping and the favourites are lost."
     */
    boolean somebodyToRead() {
        for (int p : named.get()) {
            if (!contacted.contains(p) || !offline.contains(p) && !refusing.contains(p)) {
                return true;
            }
        }
        return false;
    }

    /** Looks whether the last has gone since it last looked; said too when the grouping the service holds changes. */
    void lastGone() {
        boolean now = somebodyToRead();
        if (hadSomebody && !now && !eventing) {
            lose(source(Svc.ZGT, 1), "no usable player left");
            lose(source(Svc.CD, 1), "no usable player left");
        }
        hadSomebody = now;
    }

    private boolean hadSomebody;

    /** The players the service's grouping names now, as taken from it. */
    java.util.function.Supplier<Set<Integer>> named = Set::of;

    /** Whether an anchor other than the one asked tells the source on a subscription of its own, read once. */
    private boolean toldElsewhere(Key asked) {
        Integer anchor = anchor(asked.svc());
        if (anchor == null || anchor == asked.player()) {
            return false;
        }
        Key key = new Key(anchor, asked.svc());
        Sub sub = subs.get(key);
        return sub != null && sub.readOk && live(key).label() == Label.KNOWN;
    }

    private void silenced(int player, String why) {
        for (Svc svc : Svc.values()) {
            if (!household(svc) || eventing && Integer.valueOf(player).equals(anchor(svc))) {
                lose(source(svc, player), why);
            }
        }
        originLost.add(player);
            originRaced.remove(player);
    }

    /** The player is no longer in the household's topology: "asleep or gone". */
    void gone(int player) {
        for (Svc svc : Svc.values()) {
            ended(new Key(player, svc), "player gone");
        }
        lose(source(Svc.AV, player), "player gone");
        lose(source(Svc.RC, player), "player gone");
        originLost.add(player);
            originRaced.remove(player);
        contacted.remove(player);
        apiAnswered.remove(player);
        offline.remove(player);
        refusing.remove(player);
        departed.add(player);
        refusedSubscribe.removeIf(key -> key.player() == player);
        lastGone();
    }

    // ---- the bound -------------------------------------------------------------

    /**
     * A source whose subscription is live and whose player answers, but that no read or event has restored within the
     * retry waits (ruling 5): min(2^(n-1), sweep) after the n-th failure, and a little for the call itself.
     */
    String overdue(Svc svc, int player) {
        Source source = source(svc, player);
        Verdict live = household(svc) ? liveHousehold(svc) : live(new Key(player, svc));
        // only a player there is to ask can be expected to have been asked
        boolean unanswering = household(svc) ? nobodyUsable() : offline.contains(player) || refusing.contains(player);
        if (live.label() != Label.KNOWN || unanswering || source.heard() || source.inFlight > 0) {
            return null;
        }
        Integer owner = household(svc) ? anchor(svc) : Integer.valueOf(player);
        long since = Math.max(source.lostNanos,
            Math.max(source.lastReadNanos, eventing ? subs.get(new Key(owner, svc)).grantedAt : 0));
        // ADR-0045: "With eventing switched off the periodic read is the source: known from read to read, so a
        // change is told up to one sweep late." A source never yet read is the sweep's to read, not a lost one
        // ADR-0045 asks a failed read again within the back-off only while a subscription is live. With eventing
        // switched off there is none: "the next sweep reads it there", whatever was lost and however
        // ruled: a failed read "is asked again of the anchor of the time, after the usual wait" (1 s doubling)
        long wait = source.failures > 0 && (eventing || household(svc))
            ? Math.min(SWEEP, SECOND << Math.min(source.failures - 1, 9)) + 6 * SECOND
            // without events: whoever becomes the anchor is asked at once, and a loss asks the anchor once
            : eventing || household(svc) ? 15 * SECOND : SWEEP + 30 * SECOND;
        // "restored by a read begun after that, from whichever player answers first": one that answers is read
        if (!eventing && household(svc) && source.lossWhy.equals("no usable player left")) {
            since = Math.max(since, somebodySince);
        }
        if (!household(svc)) {
            since = Math.max(since, answeringSince.getOrDefault(player, 0L));
        }
        return now.getAsLong() - since > wait ? source.name + " lost by " + source.lossWhy + ", failures="
            + source.failures : null;
    }
}
