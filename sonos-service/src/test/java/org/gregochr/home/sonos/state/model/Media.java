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

    Media(Oracle oracle) {
        this.oracle = oracle;
    }

    /**
     * API.md: "streamTitle for a station or stream that was already loaded when the service started" is unknown:
     * whether this service started it is not known. It has stopped, and its next start is seen, once nobody has it.
     */
    void heard(int player, String uri, String enqueued) {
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
        oracle.heardUri.put(player, uri);
        words.merge(player, 1L, Long::sum);
        foundLoaded.removeIf(key -> !oracle.heardUri.containsValue(key));
    }

    private String whyEither(int player) {
        if (olderOnTop.contains(player)) {
            return Reads.BACKLOG_APPLIED_NOT_ARRIVED;
        }
        return untaken.contains(player) ? "an event the model did not take may have moved the player on"
            : "another player was found loaded with the stream";
    }

    private final java.util.Map<Integer, Long> words = new java.util.HashMap<>();

    /** How many words naming what a player is loaded with have been taken. */
    long words(int player) {
        return words.getOrDefault(player, 0L);
    }

    /** Whether the title of the stream this player is loaded with is known, as far as the run's start goes. */
    Oracle.Verdict title(int player) {
        String uri = oracle.heardUri.get(player);
        if (!foundLoaded.contains(uri)) {
            return Oracle.Verdict.KNOWN;
        }
        return !movedOn.contains(player) && uri.equals(firstHeard.get(player)) ? Oracle.Verdict.UNKNOWN
            : Oracle.Verdict.either(whyEither(player));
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
