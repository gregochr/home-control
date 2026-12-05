package org.gregochr.home.platform.core.liveness;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

/**
 * The result of evaluating every check in a {@link LivenessRegistry} once.
 *
 * @param checks each check's name and result, in name order
 */
public record LivenessReport(Map<String, Liveness> checks) {

    /** Copies the results, sorted by name. */
    public LivenessReport {
        checks = Collections.unmodifiableMap(new TreeMap<>(checks));
    }

    /**
     * Tells whether every check passed.
     *
     * @return {@code true} if no check is failing
     */
    public boolean healthy() {
        return checks.values().stream().allMatch(Liveness::healthy);
    }
}
