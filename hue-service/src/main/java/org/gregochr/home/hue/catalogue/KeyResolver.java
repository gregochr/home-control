package org.gregochr.home.hue.catalogue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.gregochr.home.platform.core.ResourceKind;

/**
 * Gives each resource of one kind its key, by the rules of STEP-3 "Keys and pins":
 * <ul>
 *   <li>a pinned key replaces the derived one, and wins a collision with a derived key;
 *   <li>a resource with no derived key, and no pin, is unresolved ({@code no-key});
 *   <li>two resources that derive the same key are all unresolved ({@code collision}): neither wins by order;
 *   <li>a pin whose id matches no resource is listed as unresolved ({@code pin-unmatched}).
 * </ul>
 */
final class KeyResolver {

    static final String COLLISION = "collision";
    static final String NO_KEY = "no-key";
    static final String PIN_UNMATCHED = "pin-unmatched";

    /**
     * One resource that wants a key.
     *
     * @param id its opaque id
     * @param derived the key its name gives, if any
     */
    record Candidate(String id, Optional<String> derived) {
    }

    /**
     * What the resolution came to.
     *
     * @param keys the key of each resolved resource, by opaque id
     * @param pinned the opaque ids whose key came from a pin
     * @param unresolved the rest
     */
    record Result(Map<String, String> keys, Set<String> pinned, List<Catalogue.Unresolved> unresolved) {
    }

    private KeyResolver() {
    }

    static Result resolve(ResourceKind kind, Map<String, String> pins, List<Candidate> candidates) {
        Map<String, String> pinnedKeyById = new HashMap<>();
        pins.forEach((key, id) -> pinnedKeyById.put(id, key));
        Set<String> present = new HashSet<>();
        candidates.forEach(candidate -> present.add(candidate.id()));

        Map<String, String> keys = new HashMap<>();
        List<Catalogue.Unresolved> unresolved = new ArrayList<>();
        Set<String> pinnedIds = new HashSet<>();
        Set<String> claimed = new HashSet<>();
        Map<String, Integer> derivedCounts = new HashMap<>();
        for (Candidate candidate : candidates) {
            String pinned = pinnedKeyById.get(candidate.id());
            if (pinned != null) {
                keys.put(candidate.id(), pinned);
                pinnedIds.add(candidate.id());
                claimed.add(pinned);
            } else {
                candidate.derived().ifPresent(key -> derivedCounts.merge(key, 1, Integer::sum));
            }
        }
        for (Candidate candidate : candidates) {
            if (keys.containsKey(candidate.id())) {
                continue;
            }
            Optional<String> derived = candidate.derived();
            if (derived.isEmpty()) {
                unresolved.add(new Catalogue.Unresolved(kind.value(), candidate.id(), NO_KEY, null));
            } else if (derivedCounts.get(derived.get()) > 1 || claimed.contains(derived.get())) {
                unresolved.add(new Catalogue.Unresolved(kind.value(), candidate.id(), COLLISION, null));
            } else {
                keys.put(candidate.id(), derived.get());
            }
        }
        pins.forEach((key, id) -> {
            if (!present.contains(id)) {
                unresolved.add(new Catalogue.Unresolved(kind.value(), id, PIN_UNMATCHED, key));
            }
        });
        return new Result(keys, Set.copyOf(pinnedIds), unresolved);
    }
}
