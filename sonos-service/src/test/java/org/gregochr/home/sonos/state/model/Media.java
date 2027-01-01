package org.gregochr.home.sonos.state.model;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** What the service has been told a player is loaded with, and what that says of a title. */
final class Media {

    private final Oracle oracle;
    /** What this run has sent, by address: the titles it was sent under; a send under none leaves the set as it was. */
    private final Map<String, Set<String>> sent = new HashMap<>();
    /** The addresses loaded at a player's first word, not sent before it. Only ever added to. */
    private final Set<String> found = new HashSet<>();
    /** Who has said what it is loaded with; a member's word of whom it follows is not such a word. */
    private final Set<Integer> spoken = new HashSet<>();
    /** The address of the last play to each player that answered Ok. */
    private final Map<Integer, String> lastOk = new HashMap<>();

    /** When the service was first answered or sent an event of what each player is loaded with. */
    private final Map<Integer, Long> firstAnswered = new HashMap<>();
    private final Map<Integer, Long> emptyUntil = new HashMap<>();

    /**
     * Whether a queue said to be filled from nothing has been named anew within the time a lane is held for a full
     * read: the event that did may not be applied yet, and a report made from the words before it is right.
     */
    boolean filledFromNothingJustNow(int player) {
        if (!emptyUntil.containsKey(player)) {
            return false;
        }
        // held longer while its lane is held: the time then runs from when it was last seen waiting, and the report
        // made as it is taken is still of the words before it
        if (oracle.eventsWaiting.test(new Oracle.Key(player, Oracle.Svc.AV))) {
            emptyUntil.put(player, oracle.time());
        }
        return oracle.time() - emptyUntil.get(player) <= 3_000_000_000L;
    }

    private final Map<String, Long> firstSent = new HashMap<>();

    Media(Oracle oracle) {
        this.oracle = oracle;
    }

    /** Noted before the send, whatever becomes of it. */
    void playSent(String uri, String title) {
        firstSent.putIfAbsent(uri, oracle.stamp());
        Set<String> titles = sent.computeIfAbsent(uri, x -> new HashSet<>());
        if (title != null) {
            titles.add(title);
        }
    }

    void playOk(int player, String uri) {
        lastOk.put(player, uri);
    }

    /** What a report or a read taken by the model says a player is loaded with. */
    void heard(int player, String uri) {
        oracle.heardUri.put(player, uri);
    }

    /**
     * ADR-0045: an address loaded at any player's first word about what it is loaded with is found, unless this run
     * had sent it, to anybody, before that word; once found its title stays unknown. A player's words are those the
     * service's listeners are told: which of the speaker's it got, and in what order, no rule says. A queue's address
     * is its source, and "a queue whose source is said only later was seen first".
     */
    void told(int player, String uri, String enqueued) {
        if (uri != null && !uri.startsWith("x-rincon:") && spoken.add(player)) {
            String loaded = uri.startsWith("x-rincon-queue:") ? enqueued : uri;
            if (loaded != null && !sent.containsKey(loaded)) {
                found.add(loaded);
            }
        }
    }

    void answered(int player, String uri) {
        if (uri != null && !uri.startsWith("x-rincon:")) {
            firstAnswered.putIfAbsent(player, oracle.stamp());
        }
    }

    /** "On a player whose first word comes after this run has sent it elsewhere". */
    boolean sentBeforeTheFirstWord(int player, String uri) {
        return firstSent.containsKey(uri)
            && firstSent.get(uri) < firstAnswered.getOrDefault(player, Long.MAX_VALUE);
    }

    boolean ownPlay(int player, String uri, String title) {
        return uri.equals(lastOk.get(player)) && Set.of(title == null ? "" : title).equals(sent.get(uri));
    }

    boolean sentAndNotFound(String uri) {
        return sent.containsKey(uri) && !found.contains(uri);
    }

    /**
     * "A title is stood by only for the coordinator's own play of an address sent under that one title, and is known
     * to be none only where the address was never sent under one."
     */
    Verdict title(int player) {
        String uri = oracle.heardUri.get(player);
        Set<String> titles = sent.getOrDefault(uri, Set.of());
        if (found.contains(uri) || titles.size() > 1 || titles.size() == 1 && !uri.equals(lastOk.get(player))) {
            return Verdict.UNKNOWN;
        }
        return Verdict.KNOWN;
    }

    /**
     * Whose event of a queue filled from nothing reached a subscription the model has none of: one not yet answered,
     * or one the model has ended with the player that left, which the service may end only a step later and take the
     * event first. It ends with the next event a held subscription brings.
     */
    final java.util.Set<Integer> unplacedFromNothing = new java.util.HashSet<>();

    /** An event has said where a queue was filled from; answers whether that had never been said. */
    boolean named(int player, String enqueued) {
        String before = oracle.originHeard.put(player, enqueued);
        if ("".equals(before) && !enqueued.isEmpty()) {
            emptyUntil.put(player, oracle.time());
        }
        return before == null;
    }

    /** What an event or a read says a player is loaded with. */
    void loaded(int player, World.Event event) {
        if (event.uri() != null) {
            heard(player, event.uri());
        }
        if (event.enqueued() != null) {
            named(player, event.enqueued());
            oracle.originLost.remove(player);
            oracle.reads.originEither.remove(player);
        }
    }
}
