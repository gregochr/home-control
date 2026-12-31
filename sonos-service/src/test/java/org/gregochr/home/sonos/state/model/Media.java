package org.gregochr.home.sonos.state.model;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** What the service has been told a player is loaded with, and what that says of a title. */
final class Media {

    private final Oracle oracle;
    /** The address each player was first heard with, and who has been heard with another one since. */
    private final Map<Integer, String> firstHeard = new HashMap<>();
    private final Set<Integer> movedOn = new java.util.HashSet<>();
    private final Set<Integer> olderOnTop = new java.util.HashSet<>();
    private final Set<Integer> untaken = new java.util.HashSet<>();
    /** The addresses something was found already loaded with, while any player is still heard with one. */
    private final Set<String> foundLoaded = new java.util.HashSet<>();

    /**
     * The plays this service sent and has had no Ok for, by player: the stream, and whether the player has been heard
     * with it. Several may be open at once: a later one that is refused leaves the earlier stream loaded.
     */
    private final Map<Integer, Map<String, Boolean>> unanswered = new java.util.HashMap<>();

    void playSent(int player, String uri) {
        unanswered.computeIfAbsent(player, p -> new java.util.HashMap<>()).putIfAbsent(uri, false);
    }

    /** A play to the player answered Ok: what was open for it is over. */
    void playOk(int player) {
        unanswered.remove(player);
    }

    /** Open until the player, heard with the stream, then says something else. */
    private void openPlays(int player, String uri) {
        Map<String, Boolean> open = unanswered.get(player);
        if (open != null) {
            open.entrySet().removeIf(play -> play.getValue() && !play.getKey().equals(uri));
            open.computeIfPresent(uri, (stream, heard) -> true);
        }
    }

    Media(Oracle oracle) {
        this.oracle = oracle;
    }

    /**
     * API.md: "streamTitle for a station or stream that was already loaded when the service started" is unknown:
     * whether this service started it is not known. It has stopped, and its next start is seen, once nobody has it.
     */
    void heard(int player, String uri, String enqueued) {
        // only the run's first word of a player's transport can find a stream already loaded; a queue, with or
        // without its source, another's address or nothing at all ends the matter for that player
        openPlays(player, uri);
        String first = firstHeard.get(player);
        if (first == null) {
            firstHeard.put(player, uri);
            if (uri.startsWith("x-sonosapi-") || uri.startsWith("http")) {
                foundLoaded.add(uri);
            }
        } else if (!first.equals(uri)) {
            movedOn.add(player);
        }
        oracle.heardUri.put(player, uri);
        foundLoaded.removeIf(key -> !oracle.heardUri.containsValue(key));
    }

    private String whyEither(int player) {
        return untaken.contains(player) ? "an event the model did not take may have moved the player on"
            : Reads.BACKLOG_APPLIED_NOT_ARRIVED;
    }

    /**
     * Whether the title of the stream this player is loaded with is known. The mark of a stream found loaded is by
     * what it is, for every player, until nobody has it.
     */
    Oracle.Verdict title(int player) {
        String uri = oracle.heardUri.get(player);
        if (uri != null && unanswered.getOrDefault(player, Map.of()).containsKey(uri)) {
            return Oracle.Verdict.UNKNOWN;
        }
        if (!foundLoaded.contains(uri)) {
            return Oracle.Verdict.KNOWN;
        }
        return olderOnTop.contains(player) || untaken.contains(player) ? Oracle.Verdict.either(whyEither(player))
            : Oracle.Verdict.UNKNOWN;
    }

    /**
     * An event the model does not take, of a subscription it holds no longer, may still be applied by the service,
     * which then sees the player move on: once nobody has the stream, this ends with it.
     */
    void saidElsewhere(int player, String uri) {
        String first = firstHeard.get(player);
        if (first != null && !first.equals(uri)) {
            movedOn.add(player);
            untaken.add(player);
        }
    }

    /**
     * A read said another address and an older event went on top of it (docs/BACKLOG.md): the service has seen the
     * player move on and back, so the stream may look newly started to it.
     */
    void olderOnTop(int player, String uri) {
        if (uri != null && !uri.equals(oracle.heardUri.get(player))) {
            movedOn.add(player);
            olderOnTop.add(player);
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
