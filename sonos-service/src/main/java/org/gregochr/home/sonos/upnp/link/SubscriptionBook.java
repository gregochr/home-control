package org.gregochr.home.sonos.upnp.link;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.ScheduledHandle;

/**
 * What the {@link SubscriptionManager} knows: one {@link Entry} per (player, service), looked up by key and by
 * callback token, the lapsing SIDs, the silent keys and whether it is closed. No I/O and no scheduling happens here;
 * every method takes this object's lock, and the manager takes the same lock around a whole transition (it is
 * reentrant). Each entry carries a generation, which is bumped whenever the entry is begun again or the book is
 * closed, so a late result for an older generation can be recognised and discarded.
 */
final class SubscriptionBook {

    /** One (player, service) and everything kept for it. Fields are guarded by the book's lock. */
    static final class Entry {
        final LinkKey key;
        InetSocketAddress address;
        long bootSeq;
        long generation;
        SubState state = new SubState.Absent();
        Lane lane;
        boolean notified;
        /** Whether this SUBSCRIBE was granted after refusals, so it is silent already and its read is still due. */
        boolean afterRefusal;
        Duration backoff;
        Deadline retryAt;
        ScheduledHandle renewTimer = () -> { };
        ScheduledHandle initialTimer = () -> { };
        ScheduledHandle retryTimer = () -> { };

        Entry(LinkKey key, Duration backoff) {
            this.key = key;
            this.backoff = backoff;
        }

        boolean absent() {
            return state instanceof SubState.Absent;
        }

        boolean subscribing() {
            return state instanceof SubState.Subscribing;
        }

        boolean active() {
            return state instanceof SubState.Active;
        }

        /** Whether a SID is held: granted, and not ended. */
        boolean held() {
            return state instanceof SubState.Active || state instanceof SubState.Renewing;
        }

        /** Whether a SUBSCRIBE retry is due later than now: the backoff is not over. */
        boolean retryPending() {
            return retryAt != null && !retryAt.hasPassed();
        }

        void cancelTimers() {
            renewTimer.cancel();
            initialTimer.cancel();
            retryTimer.cancel();
        }
    }

    /**
     * A SID whose renewal failed but whose lease may still run.
     *
     * @param key the player and service
     * @param address where the speaker is
     * @param sid the subscription id
     * @param lease when its lease ends
     */
    record Lapsing(LinkKey key, InetSocketAddress address, String sid, Lease lease) {

        @Override
        public String toString() {
            return "Lapsing[key=" + key + "]";
        }
    }

    private final Map<LinkKey, Entry> entries = new HashMap<>();
    private final Map<String, Entry> byToken = new HashMap<>();
    private final Map<Object, Lease> leases = new ConcurrentHashMap<>();
    private final List<Lapsing> lapsing = new ArrayList<>();
    private final Set<LinkKey> silent = new HashSet<>();
    private final SilenceLog silence = new SilenceLog();
    private long generations;
    private boolean closed;
    private Deadline shutdownEnd;

    /**
     * Keeps the lease where a report can read it without this lock; only a later grant replaces it. It is kept by the
     * source as {@link Sources} names it, so the household's two hold the last lease granted, whoever the anchor was.
     * An old anchor's grant cannot follow a new one's: a grant is taken only for an entry the book holds, under this
     * lock, and the old anchor's entry is dropped before the new one's is begun.
     */
    Lease granted(LinkKey key, Lease lease) {
        leases.put(Sources.source(key), lease);
        return lease;
    }

    /** Whether the last lease granted for a source has ended. */
    boolean leaseOver(Object source, LinkClocks clocks) {
        Lease last = leases.get(source);
        return last != null && last.ended(clocks);
    }

    /** What is logged about silence; its refused-key set is guarded by this book's lock, which callers hold. */
    SilenceLog silence() {
        return silence;
    }

    synchronized boolean closed() {
        return closed;
    }

    /** The end of the shutdown budget, set when the book was closed. */
    synchronized Deadline shutdownEnd() {
        return shutdownEnd;
    }

    synchronized Entry get(LinkKey key) {
        return entries.get(key);
    }

    synchronized List<Entry> all() {
        return List.copyOf(entries.values());
    }

    /** Starts (or restarts) an entry in {@code Subscribing}, under a new generation. */
    synchronized Entry begin(LinkKey key, InetSocketAddress address, long bootSeq, String token, Lane lane,
                             Duration firstBackoff) {
        Entry entry = entries.computeIfAbsent(key, k -> new Entry(k, firstBackoff));
        if (entry.address != null && !entry.address.equals(address)) {
            // A lapsing SID belongs to the address that granted it; the speaker has moved, and an UNSUBSCRIBE sent
            // there would reach whatever now has that address.
            lapsing.removeIf(lapse -> lapse.key().equals(key));
        }
        entry.cancelTimers();
        entry.address = address;
        entry.bootSeq = bootSeq;
        entry.generation = ++generations;
        entry.notified = false;
        entry.afterRefusal = false;
        entry.retryAt = null;
        entry.state = new SubState.Subscribing(token);
        entry.lane = lane;
        byToken.put(token, entry);
        return entry;
    }

    /** Leaves an entry {@code Absent}: timers cancelled, token forgotten, lane released to the caller. */
    synchronized Lane absent(Entry entry) {
        Lane lane = entry.lane;
        entry.cancelTimers();
        byToken.remove(tokenOf(entry.state));
        entry.state = new SubState.Absent();
        entry.lane = null;
        return lane;
    }

    /** Forgets an entry locally, with no UNSUBSCRIBE. Returns true if it was silent. */
    synchronized boolean drop(Entry entry) {
        entry.cancelTimers();
        byToken.remove(tokenOf(entry.state));
        if (entry.lane != null) {
            entry.lane.close();
        }
        entries.remove(entry.key);
        silence.forget(entry.key);
        return silent.remove(entry.key);
    }

    synchronized boolean silent(LinkKey key) {
        return silent.contains(key);
    }

    synchronized boolean addSilent(LinkKey key) {
        return silent.add(key);
    }

    synchronized boolean removeSilent(LinkKey key) {
        return silent.remove(key);
    }

    synchronized boolean anySilent() {
        return !silent.isEmpty();
    }

    synchronized void addLapsing(Lapsing lapse) {
        lapsing.add(lapse);
    }

    /** Takes the lapsing SIDs of a key out of the book; only those whose lease has not ended on either clock return. */
    synchronized List<Lapsing> takeLapsing(LinkKey key, LinkClocks clocks) {
        List<Lapsing> mine = lapsing.stream().filter(lapse -> lapse.key().equals(key)).toList();
        lapsing.removeAll(mine);
        return mine.stream().filter(lapse -> !lapse.lease().ended(clocks)).toList();
    }

    /**
     * Takes every SID an entry may still hold at its address: its live one, and the lapsing ones, which leave the
     * book. A SID whose lease has ended on either clock is no longer held and is left out.
     */
    synchronized List<Lapsing> takeSids(Entry entry, LinkClocks clocks) {
        List<Lapsing> sids = new ArrayList<>(takeLapsing(entry.key, clocks));
        String live = liveSid(entry);
        if (live != null && !leaseOf(entry).ended(clocks)) {
            sids.add(new Lapsing(entry.key, entry.address, live, leaseOf(entry)));
        }
        return sids;
    }

    synchronized Optional<TokenInfo> lookup(String token) {
        Entry entry = byToken.get(token);
        if (entry == null) {
            return Optional.empty();
        }
        return Optional.of(switch (entry.state) {
            case SubState.Active active -> new TokenInfo(entry.key, entry.address, active.sid(), false);
            case SubState.Renewing renewing -> new TokenInfo(entry.key, entry.address, renewing.sid(), true);
            default -> new TokenInfo(entry.key, entry.address, null, true);
        });
    }

    /**
     * Decides what a NOTIFY does, against the subscription's state now: a SUBSCRIBE in flight queues it (the lane
     * filters by the granted SID), an active subscription takes only its own SID, and a renewal in flight queues
     * its own SID and holds any other, at once and under this lock, so that the renewal's adoption (which runs under
     * it too) queues a held event ahead of every event that arrives after it. A queued event counts as the
     * subscription's first event; a held one counts only if the renewal adopts its SID.
     *
     * @param token the callback token
     * @param event the event
     * @param silenceChanged what to run when the event ended the subscription's silence
     * @return what to do outside the lock, or empty for a token the book does not hold or an SID that is not its
     */
    synchronized Optional<Runnable> deliveryOf(String token, Lane.Event event, Runnable silenceChanged) {
        Entry entry = byToken.get(token);
        if (entry == null) {
            return Optional.empty();
        }
        Lane lane = entry.lane;
        Lane.Event arrived = lane.stamped(event);
        Runnable deliver = switch (entry.state) {
            case SubState.Active active -> event.sid().equals(active.sid()) ? () -> lane.offer(arrived) : null;
            case SubState.Renewing renewing -> event.sid().equals(renewing.sid()) ? () -> lane.offer(arrived)
                : held(lane, arrived);
            default -> () -> lane.offer(arrived);
        };
        if (deliver == null) {
            return Optional.empty();
        }
        boolean held = entry.state instanceof SubState.Renewing renewing && !event.sid().equals(renewing.sid());
        entry.notified |= !held;
        if (!held) {
            entry.afterRefusal = false;
        }
        boolean cleared = !held && silent.remove(entry.key);
        Runnable endedLine = endOfSilence(cleared, entry.key);
        return Optional.of(() -> {
            deliver.run();
            if (cleared) {
                endedLine.run();
                silenceChanged.run();
            }
        });
    }

    /** Holds an event of a SID a renewal may grant; one the held have no room for is a loss, counted at once. */
    private static Runnable held(Lane lane, Lane.Event event) {
        if (lane.hold(event)) {
            lane.gap();
        }
        return () -> { };
    }

    /** The line for a silence that just ended (nothing to run if it did not), decided under the lock. */
    private Runnable endOfSilence(boolean cleared, LinkKey key) {
        return cleared ? silence.ended(key) : () -> { };
    }

    synchronized int activeCount() {
        return (int) entries.values().stream().filter(entry -> leaseOf(entry) != null).count();
    }

    /** How many lapsing SIDs the book still holds, ended or not (a test seam). */
    synchronized int lapsingCount() {
        return lapsing.size();
    }

    /** Forgets lapsing SIDs whose lease has ended, and returns the live entries whose lease has too. */
    synchronized List<Entry> expired(LinkClocks clocks) {
        lapsing.removeIf(lapse -> lapse.lease().ended(clocks));
        return entries.values().stream().filter(entry -> {
            Lease lease = leaseOf(entry);
            return lease != null && lease.ended(clocks);
        }).toList();
    }

    /**
     * Closes the book: every generation is bumped, everything is forgotten, and the SIDs that may still hold a
     * lease (active, renewing and lapsing, whose lease has not ended on either clock) are returned for unsubscribing.
     */
    synchronized List<Lapsing> close(LinkClocks clocks, Deadline budgetEnd) {
        List<Lapsing> targets = new ArrayList<>();
        closed = true;
        shutdownEnd = budgetEnd;
        for (Entry entry : entries.values()) {
            entry.cancelTimers();
            entry.generation = ++generations;
            if (entry.lane != null) {
                entry.lane.close();
            }
            if (liveSid(entry) != null && !leaseOf(entry).ended(clocks)) {
                targets.add(new Lapsing(entry.key, entry.address, liveSid(entry), leaseOf(entry)));
            }
        }
        lapsing.stream().filter(lapse -> !lapse.lease().ended(clocks)).forEach(targets::add);
        entries.clear();
        byToken.clear();
        lapsing.clear();
        silent.clear();
        silence.clear();
        return targets;
    }

    private static String liveSid(Entry entry) {
        return switch (entry.state) {
            case SubState.Active active -> active.sid();
            case SubState.Renewing renewing -> renewing.sid();
            default -> null;
        };
    }

    static Lease leaseOf(Entry entry) {
        return switch (entry.state) {
            case SubState.Active active -> active.lease();
            case SubState.Renewing renewing -> renewing.lease();
            default -> null;
        };
    }

    static String tokenOf(SubState state) {
        return switch (state) {
            case SubState.Subscribing subscribing -> subscribing.token();
            case SubState.Active active -> active.token();
            case SubState.Renewing renewing -> renewing.token();
            case SubState.Absent absent -> null;
        };
    }
}
