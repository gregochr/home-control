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

    synchronized Entry byToken(String token) {
        return byToken.get(token);
    }

    synchronized List<Entry> all() {
        return List.copyOf(entries.values());
    }

    /** Starts (or restarts) an entry in {@code Subscribing}, under a new generation. */
    synchronized Entry begin(LinkKey key, InetSocketAddress address, long bootSeq, String token, Lane lane,
                             Duration firstBackoff) {
        Entry entry = entries.computeIfAbsent(key, k -> new Entry(k, firstBackoff));
        entry.cancelTimers();
        entry.address = address;
        entry.bootSeq = bootSeq;
        entry.generation = ++generations;
        entry.notified = false;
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

    synchronized Optional<TokenInfo> lookup(String token) {
        Entry entry = byToken.get(token);
        if (entry == null) {
            return Optional.empty();
        }
        String sid = switch (entry.state) {
            case SubState.Active active -> active.sid();
            case SubState.Renewing renewing -> renewing.sid();
            default -> null;
        };
        return Optional.of(new TokenInfo(entry.key, entry.address, sid));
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
            String sid = switch (entry.state) {
                case SubState.Active active -> active.sid();
                case SubState.Renewing renewing -> renewing.sid();
                default -> null;
            };
            if (sid != null) {
                targets.add(new Lapsing(entry.key, entry.address, sid, expiry(entry)));
            }
        }
        lapsing.stream().filter(lapse -> lapse.expiresAt().isAfter(now)).forEach(targets::add);
        entries.clear();
        byToken.clear();
        lapsing.clear();
        silent.clear();
        return targets;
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
