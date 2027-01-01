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
    /** The same, of a word the model did not take and the service may have. */
    private final Set<String> maybeFound = new HashSet<>();
    /** Who has said what it is loaded with; a member's word of whom it follows is not such a word. */
    private final Set<Integer> spoken = new HashSet<>();
    private final Set<Integer> maybeSpoken = new HashSet<>();
    /** The address of the last play to each player that answered Ok. */
    private final Map<Integer, String> lastOk = new HashMap<>();

    Media(Oracle oracle) {
        this.oracle = oracle;
    }

    /** Noted before the send, whatever becomes of it. */
    void playSent(String uri, String title) {
        Set<String> titles = sent.computeIfAbsent(uri, x -> new HashSet<>());
        if (title != null) {
            titles.add(title);
        }
    }

    void playOk(int player, String uri) {
        lastOk.put(player, uri);
    }

    /**
     * ADR-0045: an address loaded at any player's first word about what it is loaded with is found, unless this run
     * had sent it, to anybody, before that word; once found its title stays unknown.
     */
    void heard(int player, String uri, String enqueued) {
        if (!uri.startsWith("x-rincon:") && spoken.add(player) && !sent.containsKey(uri)) {
            (maybeSpoken.contains(player) ? maybeFound : found).add(uri);
        }
        oracle.heardUri.put(player, uri);
    }

    /**
     * "A title is stood by only for the coordinator's own play of an address sent under that one title, and is known
     * to be none only where the address was never sent under one."
     */
    Oracle.Verdict title(int player) {
        String uri = oracle.heardUri.get(player);
        Set<String> titles = sent.getOrDefault(uri, Set.of());
        if (found.contains(uri) || titles.size() > 1 || titles.size() == 1 && !uri.equals(lastOk.get(player))) {
            return Oracle.Verdict.UNKNOWN;
        }
        return maybeFound.contains(uri)
            ? Oracle.Verdict.either("an event the model did not take may have been a player's first word")
            : Oracle.Verdict.KNOWN;
    }

    /**
     * An event the model does not take, of a subscription it holds no longer, may still be applied by the service,
     * and so be the first word it hears of the player.
     */
    void saidElsewhere(int player, String uri) {
        mayHaveSaid(player, uri);
    }

    /** A read said another address and an older event went on top of it (docs/BACKLOG.md). */
    void olderOnTop(int player, String uri) {
        if (uri != null) {
            mayHaveSaid(player, uri);
        }
    }

    private void mayHaveSaid(int player, String uri) {
        if (!uri.startsWith("x-rincon:") && !spoken.contains(player)) {
            maybeSpoken.add(player);
            if (!sent.containsKey(uri)) {
                maybeFound.add(uri);
            }
        }
    }

    /** What an event or a read says a player is loaded with. */
    void loaded(int player, World.Event event) {
        if (event.uri() != null) {
            heard(player, event.uri(), event.enqueued());
        }
        if (event.enqueued() != null) {
            oracle.originHeard.put(player, event.enqueued());
            oracle.originLost.remove(player);
            oracle.originRaced.remove(player);
        }
    }
}
