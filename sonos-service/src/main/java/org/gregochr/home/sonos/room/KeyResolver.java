package org.gregochr.home.sonos.room;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Gives every device of one kind its key: a pin wins, otherwise the key derived from its name, unless two devices
 * derive the same one (then neither has a key, unless pinned) or a pin already took it.
 */
final class KeyResolver {

    static final String COLLISION = "collision";
    static final String NO_KEY = "no-key";
    static final String PIN_UNMATCHED = "pin-unmatched";

    /**
     * A device to give a key.
     *
     * @param id the device's hashed id
     * @param derived the key its name gives, if any
     */
    record Candidate(String id, Optional<String> derived) {
    }

    /**
     * The outcome.
     *
     * @param keys the key of each device that got one, by hashed id
     * @param pinned the hashed ids whose key came from a pin
     * @param unresolved the devices and pins that did not resolve
     */
    record Result(Map<String, String> keys, Set<String> pinned, List<Catalogue.Unresolved> unresolved) {
    }

    private KeyResolver() {
    }

    static Result resolve(String kind, Map<String, String> pins, List<Candidate> candidates) {
        Map<String, String> pinnedKeyById = pins.entrySet().stream()
            .collect(Collectors.toMap(Map.Entry::getValue, Map.Entry::getKey));
        Map<String, String> keys = new HashMap<>();
        Map<String, Long> derivedCounts = candidates.stream().filter(c -> !pinnedKeyById.containsKey(c.id()))
            .flatMap(c -> c.derived().stream()).collect(Collectors.groupingBy(key -> key, Collectors.counting()));
        candidates.forEach(c -> Optional.ofNullable(pinnedKeyById.get(c.id())).ifPresent(key -> keys.put(c.id(),
            key)));
        Set<String> pinned = Set.copyOf(keys.keySet());
        Set<String> claimed = Set.copyOf(keys.values());
        List<Catalogue.Unresolved> unresolved = new ArrayList<>();
        for (Candidate candidate : candidates) {
            if (keys.containsKey(candidate.id())) {
                continue;
            }
            Optional<String> derived = candidate.derived();
            if (derived.isEmpty()) {
                unresolved.add(new Catalogue.Unresolved(kind, candidate.id(), NO_KEY, null));
            } else if (derivedCounts.get(derived.get()) > 1 || claimed.contains(derived.get())) {
                unresolved.add(new Catalogue.Unresolved(kind, candidate.id(), COLLISION, null));
            } else {
                keys.put(candidate.id(), derived.get());
            }
        }
        Set<String> present = candidates.stream().map(Candidate::id).collect(Collectors.toSet());
        pins.forEach((key, id) -> {
            if (!present.contains(id)) {
                unresolved.add(new Catalogue.Unresolved(kind, id, PIN_UNMATCHED, key));
            }
        });
        return new Result(keys, pinned, unresolved);
    }
}
