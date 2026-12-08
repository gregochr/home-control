package org.gregochr.home.sonos.upnp.link;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
        Duration backoff;
        Instant retryAt;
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

        /** Whether a SUBSCRIBE retry is due later than {@code now}: the backoff is not over. */
        boolean retryPending(Instant now) {
            return retryAt != null && retryAt.isAfter(now);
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
     * @param expiresAt when its lease ends
     */
    record Lapsing(LinkKey key, InetSocketAddress address, String sid, Instant expiresAt) {

        @Override
        public String toString() {
            return "Lapsing[key=" + key + "]";
        }
    }

    private final Map<LinkKey, Entry> entries = new HashMap<>();
    private final Map<String, Entry> byToken = new HashMap<>();
    private final List<Lapsing> lapsing = new ArrayList<>();
    private final Set<LinkKey> silent = new HashSet<>();
    private long generations;
    private boolean closed;
    private Instant closedAt;

    synchronized boolean closed() {
        return closed;
    }

    synchronized Instant closedAt() {
        return closedAt;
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
        return silent.remove(entry.key);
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

    synchronized List<Lapsing> takeLapsing(LinkKey key) {
        List<Lapsing> mine = lapsing.stream().filter(lapse -> lapse.key().equals(key)).toList();
        lapsing.removeAll(mine);
        return mine;
    }

    /**
     * Takes every SID an entry may still hold at its address: its live one, and the lapsing ones, which leave the
     * book.
     */
    synchronized List<Lapsing> takeSids(Entry entry) {
        List<Lapsing> sids = new ArrayList<>(takeLapsing(entry.key));
        String live = liveSid(entry);
        if (live != null) {
            sids.add(new Lapsing(entry.key, entry.address, live, expiry(entry)));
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
     * its own SID and holds any other. A queued event counts as the subscription's first event; a held one counts
     * only if the renewal adopts its SID.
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
        LinkKey key = entry.key;
        long generation = entry.generation;
        Runnable deliver = switch (entry.state) {
            case SubState.Active active -> event.sid().equals(active.sid()) ? () -> lane.offer(event) : null;
            case SubState.Renewing renewing -> event.sid().equals(renewing.sid()) ? () -> lane.offer(event)
                : () -> {
                    if (lane.hold(event) && heard(key, generation, event.sid())) {
                        silenceChanged.run();
                    }
                };
            default -> () -> lane.offer(event);
        };
        if (deliver == null) {
            return Optional.empty();
        }
        boolean held = entry.state instanceof SubState.Renewing renewing && !event.sid().equals(renewing.sid());
        entry.notified |= !held;
        boolean cleared = !held && silent.remove(entry.key);
        return Optional.of(() -> {
            deliver.run();
            if (cleared) {
                silenceChanged.run();
            }
        });
    }

    /**
     * An event that was held for a renewal turned out to be the adopted SID's: the subscription has now heard from
     * the speaker. It counts only if the entry is still the same generation and still active under that SID.
     *
     * @return whether the subscription was silent and no longer is
     */
    private synchronized boolean heard(LinkKey key, long generation, String sid) {
        Entry entry = entries.get(key);
        if (entry == null || entry.generation != generation || !(entry.state instanceof SubState.Active active)
            || !active.sid().equals(sid)) {
            return false;
        }
        entry.notified = true;
        return silent.remove(key);
    }

    synchronized int activeCount() {
        return (int) entries.values().stream().filter(entry -> expiry(entry) != null).count();
    }

    /** Forgets lapsing SIDs whose lease has ended, and returns the live entries whose lease has too. */
    synchronized List<Entry> expired(Instant now) {
        lapsing.removeIf(lapse -> !lapse.expiresAt().isAfter(now));
        return entries.values().stream().filter(entry -> {
            Instant expires = expiry(entry);
            return expires != null && !expires.isAfter(now);
        }).toList();
    }

    /**
     * Closes the book: every generation is bumped, everything is forgotten, and the SIDs that may still hold a
     * lease (active, renewing, and unexpired lapsing) are returned for unsubscribing.
     */
    synchronized List<Lapsing> close(Instant now) {
        List<Lapsing> targets = new ArrayList<>();
        closed = true;
        closedAt = now;
        for (Entry entry : entries.values()) {
            entry.cancelTimers();
            entry.generation = ++generations;
            if (entry.lane != null) {
                entry.lane.close();
            }
            if (liveSid(entry) != null) {
                targets.add(new Lapsing(entry.key, entry.address, liveSid(entry), expiry(entry)));
            }
        }
        lapsing.stream().filter(lapse -> lapse.expiresAt().isAfter(now)).forEach(targets::add);
        entries.clear();
        byToken.clear();
        lapsing.clear();
        silent.clear();
        return targets;
    }

    private static String liveSid(Entry entry) {
        return switch (entry.state) {
            case SubState.Active active -> active.sid();
            case SubState.Renewing renewing -> renewing.sid();
            default -> null;
        };
    }

    static Instant expiry(Entry entry) {
        return switch (entry.state) {
            case SubState.Active active -> active.expiresAt();
            case SubState.Renewing renewing -> renewing.expiresAt();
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
