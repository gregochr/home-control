package org.gregochr.home.platform.core.problem;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * An RFC 9457 problem: what went wrong with a command or request, in a form every service shares.
 *
 * <p>The {@code detail} and extension values must never carry a stack trace or an exception message.
 *
 * @param type the kind of problem, which fixes the {@code type} URI and the HTTP status
 * @param title a short, stable summary
 * @param detail what happened this time, or null
 * @param extensions extra members, flattened into the problem JSON; null means none
 */
public record Problem(ProblemType type, String title, String detail, Map<String, String> extensions) {

    private static final Set<String> RESERVED = Set.of("type", "title", "status", "detail");

    /**
     * Copies the extensions and checks the parts.
     *
     * @throws NullPointerException if {@code type} or {@code title} is null
     * @throws IllegalArgumentException if an extension is named like a standard member
     */
    public Problem {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(title, "title");
        Map<String, String> copy = extensions == null ? Map.of() : new LinkedHashMap<>(extensions);
        for (String name : copy.keySet()) {
            if (RESERVED.contains(name)) {
                throw new IllegalArgumentException("Extension '" + name + "' clashes with a standard member");
            }
        }
        extensions = Collections.unmodifiableMap(copy);
    }

    /**
     * Returns the problem's {@code type} URI.
     *
     * @return {@code urn:home-control:problem:<slug>}
     */
    public String typeUri() {
        return type.uri();
    }

    /**
     * Returns the HTTP status for this problem.
     *
     * @return the status code
     */
    public int status() {
        return type.status();
    }
}
