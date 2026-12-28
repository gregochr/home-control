package org.gregochr.home.deck.companion;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Variables that must never disagree in Companion: a button acts on the {@code guard} while it shows the
 * {@code parts}, so Companion holds either a guard that matches the parts or an empty one, at every moment, also
 * after a stop in the middle. Whenever a part is to be sent (a change, or Companion's content being unknown) the
 * guard is emptied first, then each part is sent, and the new guard only once every part has been taken. The set is
 * sent from wherever it got to: what to send next follows from what Companion is known to hold, so a failure is
 * retried from there and a newer value replaces the rest.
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

    /**
     * What to send next, given what is wanted and what Companion is known to hold.
     *
     * @param wanted the latest values offered
     * @param confirmed the values Companion has taken and still holds, as far as is known
     * @return the next request, or empty if there is nothing to send or not every variable has been offered
     */
    Optional<PushBook.Push> next(Map<String, String> wanted, Map<String, String> confirmed) {
        if (!wanted.keySet().containsAll(parts) || !wanted.containsKey(guard)) {
            return Optional.empty();
        }
        for (String part : parts) {
            if (!wanted.get(part).equals(confirmed.get(part))) {
                return Optional.of(EMPTY.equals(confirmed.get(guard)) ? new PushBook.Push(part, wanted.get(part))
                    : new PushBook.Push(guard, EMPTY));
            }
        }
        return wanted.get(guard).equals(confirmed.get(guard)) ? Optional.empty()
            : Optional.of(new PushBook.Push(guard, wanted.get(guard)));
    }
}
