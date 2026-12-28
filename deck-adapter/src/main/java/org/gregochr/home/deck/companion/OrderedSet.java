package org.gregochr.home.deck.companion;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Variables that must never disagree in Companion: a button acts on the {@code guard} while it shows the
 * {@code parts}, so Companion holds either a guard that matches the parts or an empty one, at every moment, also
 * after a stop in the middle. Whenever a part is to be changed (a new value, or Companion's content being unknown)
 * the guard is emptied first, then each part is sent, and the new guard only once every part has been taken. A set
 * that Companion is known to hold as wanted can be sent again as it is, with nothing emptied. The set is sent from
 * wherever it got to: what to send next follows from what Companion is known to hold, so a failure is retried from
 * there and a newer value replaces the rest.
 *
 * @param parts the variables that describe, in the order they are sent
 * @param guard the variable that is acted on
 */
public record OrderedSet(List<String> parts, String guard) {

    private static final String EMPTY = "";

    /**
     * Copies the parts.
     */
    public OrderedSet {
        parts = List.copyOf(parts);
    }

    /** Every variable of the set, in the order they are sent: the parts, then the guard. */
    List<String> members() {
        return Stream.concat(parts.stream(), Stream.of(guard)).toList();
    }

    /** Whether every variable has been offered and Companion is known to hold exactly that. */
    boolean holds(Map<String, String> wanted, Map<String, String> confirmed) {
        return members().stream().allMatch(name -> wanted.containsKey(name)
            && wanted.get(name).equals(confirmed.get(name)));
    }

    /** How many requests are left until Companion holds the set as wanted, the guard filled. */
    long left(Map<String, String> wanted, Map<String, String> confirmed) {
        long stale = parts.stream().filter(part -> !wanted.get(part).equals(confirmed.get(part))).count();
        return stale + 1 + (stale > 0 && !EMPTY.equals(confirmed.get(guard)) ? 1 : 0);
    }

    /**
     * What to send next, given what is wanted and what Companion is known to hold.
     *
     * @param wanted the latest values offered
     * @param confirmed the values Companion has taken and still holds, as far as is known
     * @param again the variables to send once more though Companion holds them
     * @return the next request, or empty if there is nothing to send or not every variable has been offered
     */
    Optional<PushBook.Push> next(Map<String, String> wanted, Map<String, String> confirmed, Set<String> again) {
        if (!members().stream().allMatch(wanted::containsKey)) {
            return Optional.empty();
        }
        for (String part : parts) {
            if (!wanted.get(part).equals(confirmed.get(part))) {
                return Optional.of(EMPTY.equals(confirmed.get(guard)) ? new PushBook.Push(part, wanted.get(part))
                    : new PushBook.Push(guard, EMPTY));
            }
        }
        if (!wanted.get(guard).equals(confirmed.get(guard))) {
            return Optional.of(new PushBook.Push(guard, wanted.get(guard)));
        }
        return members().stream().filter(again::contains).findFirst()
            .map(name -> new PushBook.Push(name, wanted.get(name)));
    }
}
