package org.gregochr.home.deck.companion;

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;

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
 *
 * <p>Variables of an {@link OrderedSet} are sent only in that set's order, whichever of them comes up first. A set
 * that has begun is finished before anything else, while Companion takes each request, so that its guard stays empty
 * no longer than the few requests take. Anything but a 2xx ends that: the set's variables join the back of the queue
 * (or wait, with a missing or parked one, for the resync), so a set never holds other variables up. A resync does not
 * forget what Companion holds of a set, or every button would be dead for a moment each time: a set it holds as
 * wanted is sent {@code again} as it is. Only an unknown result, or Companion coming back, empties its guard.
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
    private final Map<String, OrderedSet> sets = new HashMap<>();
    /** The set whose last request Companion took, to be carried on with; null if none. */
    private OrderedSet begun;
    private final Map<String, String> wanted = new LinkedHashMap<>();
    private final Map<String, String> confirmed = new HashMap<>();
    private final Set<String> pending = new LinkedHashSet<>();
    private final Set<String> missing = new HashSet<>();
    private final Set<String> parked = new HashSet<>();
    /** Set variables to send once more though Companion holds them: the periodic resync of an unchanged set. */
    private final Set<String> again = new HashSet<>();
    /**
     * The guards this book has emptied, or may have, and not refilled. Unlike what Companion holds, it is never
     * forgotten: a stopping pusher refills these.
     */
    private final Set<String> emptied = new LinkedHashSet<>();
    private final Set<String> missingLogged = new HashSet<>();
    private final Set<String> parkedLogged = new HashSet<>();
    private Push inFlight;
    private Reach reach = Reach.UNKNOWN;

    PushBook(Set<String> names) {
        this(names, List.of());
    }

    PushBook(Set<String> names, List<OrderedSet> ordered) {
        this.names = Set.copyOf(names);
        for (OrderedSet set : ordered) {
            requireKnown(set.guard());
            sets.put(set.guard(), set);
            set.parts().forEach(part -> {
                requireKnown(part);
                sets.put(part, set);
            });
        }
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

    /**
     * Takes the next request of a set that has begun, else of the first pending variable that can be sent, and marks
     * it in flight.
     */
    Optional<Push> next() {
        Optional<Push> push = ofBegun();
        for (Iterator<String> each = pending.iterator(); push.isEmpty() && each.hasNext();) {
            String name = each.next();
            OrderedSet set = sets.get(name);
            push = set == null ? sendable(new Push(name, wanted.get(name))) : ofSet(set);
        }
        push.ifPresent(this::fly);
        return push;
    }

    /**
     * The next request that refills a guard this book emptied, and nothing else: what a stopping pusher still sends.
     * The set nearest to done comes first. A guard wanted empty is done, and a set with a missing or parked variable
     * in its way is passed over.
     *
     * @param givenUp the guards of the sets no longer to be tried
     * @return the request, marked in flight, or empty if there is none
     */
    Optional<Push> nextToFinish(Set<String> givenUp) {
        Optional<Push> push = unfinished(givenUp)
            .sorted(Comparator.comparingLong((OrderedSet set) -> set.left(wanted, confirmed)))
            .map(this::ofSet).flatMap(Optional::stream).findFirst();
        push.ifPresent(this::fly);
        return push;
    }

    /** Whether any emptied guard still wants its value. */
    boolean hasUnfinished(Set<String> givenUp) {
        return unfinished(givenUp).findAny().isPresent();
    }

    private Stream<OrderedSet> unfinished(Set<String> givenUp) {
        return emptied.stream().filter(guard -> !givenUp.contains(guard) && !"".equals(wanted.get(guard)))
            .map(sets::get);
    }

    /** The guard of the set a variable belongs to, or the variable itself. */
    String guardOf(String name) {
        OrderedSet set = sets.get(name);
        return set == null ? name : set.guard();
    }

    private void fly(Push push) {
        pending.remove(push.name());
        inFlight = push;
    }

    private Optional<Push> ofBegun() {
        return begun == null ? Optional.empty() : ofSet(begun);
    }

    private Optional<Push> ofSet(OrderedSet set) {
        return set.next(wanted, confirmed, again).flatMap(this::sendable);
    }

    private Optional<Push> sendable(Push push) {
        return missing.contains(push.name()) || parked.contains(push.name()) ? Optional.empty() : Optional.of(push);
    }

    /** Records how the request in flight ended, and judges that variable against what is wanted now. */
    void record(Push push, PushResult result) {
        inFlight = null;
        // Unless Companion takes it, what it holds for this variable is unknown from now on.
        confirmed.remove(push.name());
        again.remove(push.name());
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
                // The request may have reached Companion before it failed.
                if (reach != Reach.DOWN) {
                    reach = Reach.DOWN;
                    LOG.warn("Companion is not answering ({}): every value is kept and sent when it is back",
                        downResult.kind());
                }
            }
            // The caller was interrupted: the request may have been taken, and nothing says Companion is down.
            case PushResult.Interrupted _ -> {
            }
        }
        judge(push.name());
        noteGuard(push, result);
        carryOn(sets.get(push.name()), result instanceof PushResult.Ok);
    }

    /** Remembers a guard that was emptied, or may have been, until it is filled again. */
    private void noteGuard(Push push, PushResult result) {
        OrderedSet set = sets.get(push.name());
        if (set == null || !set.guard().equals(push.name())) {
            return;
        }
        boolean refused = result instanceof PushResult.Missing || result instanceof PushResult.Rejected;
        if (push.value().isEmpty()) {
            if (!refused) {
                emptied.add(push.name());
            }
        } else if (result instanceof PushResult.Ok) {
            emptied.remove(push.name());
        }
    }

    /** Carries a set on after a request Companion took; otherwise its variables give way to the others. */
    private void carryOn(OrderedSet set, boolean taken) {
        begun = taken && set != null && set.next(wanted, confirmed, again).isPresent() ? set : null;
        if (set != null && !taken) {
            set.members().stream().filter(pending::remove).toList().forEach(pending::add);
        }
    }

    /**
     * Forgets what Companion refused and, but for the sets, what it holds, so every variable is sent again from what
     * is wanted; a set Companion holds as wanted is sent again as it is. What
     * is already pending keeps its place at the head of the queue and the variables made pending now join behind
     * it, so when a full pass takes longer than the resync period each resync carries on where the last one stopped
     * and every variable gets its turn.
     */
    void resync() {
        confirmed.keySet().removeIf(name -> !sets.containsKey(name));
        sets.values().stream().filter(set -> set.holds(wanted, confirmed))
            .forEach(set -> again.addAll(set.members()));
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
            again.clear();
            wanted.keySet().forEach(this::judge);
            LOG.info("Companion is answering again: every variable is sent again");
        }
    }

    private void judge(String name) {
        String want = wanted.get(name);
        String holds = inFlight != null && inFlight.name().equals(name) ? inFlight.value() : confirmed.get(name);
        // Every caller judges a name that was offered, so a wanted value always exists.
        if (want.equals(holds) && !again.contains(name)) {
            pending.remove(name);
        } else {
            pending.add(name);
        }
    }
}
