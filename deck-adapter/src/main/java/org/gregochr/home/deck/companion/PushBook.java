package org.gregochr.home.deck.companion;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * What the pusher knows about each variable, and every rule about what to send next (STEP-5 5b, "The pusher"):
 * dedupe, coalescing, the in-flight reversal, 404 and 4xx handling, and the Companion-is-back re-push. It has no
 * thread and no clock: the caller holds one lock around every call, and {@link Pusher} adds the waiting.
 *
 * <p>Per variable it keeps {@code wanted} (the latest value offered), {@code confirmed} (the last value Companion
 * took) and at most one value in flight. A variable is <em>pending</em> when {@code wanted} differs from what
 * Companion will hold once the request in flight ends: that request's value while one is in flight, else
 * {@code confirmed}. When a request ends the variable is judged again against {@code wanted}, so a value that
 * changed back meanwhile is sent again. {@code pending}, {@code confirmed}, {@code missing} and {@code parked} hold
 * only the configured names, so they are bounded by the layout. Nothing here logs a value.
 */
final class PushBook {

    /**
     * One request to make.
     *
     * @param name the variable
     * @param value the value to set
     */
    record Push(String name, String value) {
    }

    private static final Logger LOG = LoggerFactory.getLogger(PushBook.class);

    private final Set<String> names;
    private final Map<String, String> wanted = new LinkedHashMap<>();
    private final Map<String, String> confirmed = new HashMap<>();
    private final Set<String> pending = new LinkedHashSet<>();
    private final Set<String> missing = new HashSet<>();
    private final Set<String> parked = new HashSet<>();
    private final Set<String> missingLogged = new HashSet<>();
    private final Set<String> parkedLogged = new HashSet<>();
    private Push inFlight;
    private Reach reach = Reach.UNKNOWN;

    PushBook(Set<String> names) {
        this.names = Set.copyOf(names);
    }

    /** Checks that a name is one of the configured variables. */
    void requireKnown(String name) {
        if (!names.contains(name)) {
            throw new IllegalArgumentException("Not a configured variable: " + name);
        }
    }

    /** Records the latest value wanted for a variable. */
    void offer(String name, String value) {
        requireKnown(name);
        wanted.put(name, value);
        judge(name);
    }

    /** Takes the first pending variable that is neither missing nor parked, and marks it in flight. */
    Optional<Push> next() {
        for (Iterator<String> each = pending.iterator(); each.hasNext();) {
            String name = each.next();
            if (!missing.contains(name) && !parked.contains(name)) {
                each.remove();
                inFlight = new Push(name, wanted.get(name));
                return Optional.of(inFlight);
            }
        }
        return Optional.empty();
    }

    /** Records how the request in flight ended, and judges that variable against what is wanted now. */
    void record(Push push, PushResult result) {
        inFlight = null;
        switch (result) {
            case PushResult.Ok _ -> {
                reachable();
                confirmed.put(push.name(), push.value());
                missingLogged.remove(push.name());
                parkedLogged.remove(push.name());
            }
            case PushResult.Missing _ -> {
                reachable();
                missing.add(push.name());
                if (missingLogged.add(push.name())) {
                    LOG.warn("Companion has no custom variable {}: create it there (GET /v1/variables lists every "
                        + "name); it is tried again at the next resync", push.name());
                }
            }
            case PushResult.Rejected rejected -> {
                reachable();
                parked.add(push.name());
                if (parkedLogged.add(push.name())) {
                    LOG.warn("Companion refused {} with status {}: it is parked until the next resync",
                        push.name(), rejected.status());
                }
            }
            case PushResult.Down downResult -> {
                // The request may have reached Companion before it failed, so what Companion holds is unknown now.
                confirmed.remove(push.name());
                if (reach != Reach.DOWN) {
                    reach = Reach.DOWN;
                    LOG.warn("Companion is not answering ({}): every value is kept and sent when it is back",
                        downResult.kind());
                }
            }
            // The caller was interrupted: the request may have been taken, and nothing says Companion is down.
            case PushResult.Interrupted _ -> confirmed.remove(push.name());
        }
        judge(push.name());
    }

    /**
     * Forgets what Companion holds and what it refused, so every variable is sent again from what is wanted. What
     * is already pending keeps its place at the head of the queue and the variables made pending now join behind
     * it, so when a full pass takes longer than the resync period each resync carries on where the last one stopped
     * and every variable gets its turn.
     */
    void resync() {
        confirmed.clear();
        missing.clear();
        parked.clear();
        wanted.keySet().forEach(this::judge);
    }

    /** Whether Companion already holds exactly this value for the variable. */
    boolean confirms(String name, String value) {
        return value.equals(confirmed.get(name));
    }

    PushStatus status(String name) {
        requireKnown(name);
        if (missing.contains(name)) {
            return PushStatus.MISSING;
        }
        if (parked.contains(name)) {
            return PushStatus.PARKED;
        }
        String want = wanted.get(name);
        if (want == null) {
            return PushStatus.UNPUSHED;
        }
        boolean flying = inFlight != null && inFlight.name().equals(name);
        return want.equals(confirmed.get(name)) && !flying ? PushStatus.OK : PushStatus.PENDING;
    }

    Reach reach() {
        return reach;
    }

    /** Every configured variable's status, in name order. */
    Map<String, PushStatus> statuses() {
        Map<String, PushStatus> all = new TreeMap<>();
        names.forEach(name -> all.put(name, status(name)));
        return all;
    }

    /** How many variables are waiting to be sent: pending and neither missing nor parked. */
    int pendingCount() {
        return (int) pending.stream().filter(name -> !missing.contains(name) && !parked.contains(name)).count();
    }

    int missingCount() {
        return missing.size();
    }

    int parkedCount() {
        return parked.size();
    }

    /** Companion answered: if it had stopped answering, it is back and may have lost every value. */
    private void reachable() {
        Reach before = reach;
        reach = Reach.UP;
        if (before == Reach.DOWN) {
            confirmed.clear();
            wanted.keySet().forEach(this::judge);
            LOG.info("Companion is answering again: every variable is sent again");
        }
    }

    private void judge(String name) {
        String want = wanted.get(name);
        String holds = inFlight != null && inFlight.name().equals(name) ? inFlight.value() : confirmed.get(name);
        // Every caller judges a name that was offered, so a wanted value always exists.
        if (want.equals(holds)) {
            pending.remove(name);
        } else {
            pending.add(name);
        }
    }
}
