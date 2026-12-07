package org.gregochr.home.platform.core.http;

import java.util.ArrayList;
import java.util.List;

/** Walks a failure's cause chain. */
public final class Causes {

    /** How many causes are looked at, the failure itself included. */
    public static final int MAX_DEPTH = 10;

    private Causes() {
    }

    /**
     * Lists a failure and its causes, outermost first, to {@link #MAX_DEPTH}.
     *
     * @param failure the failure
     * @return the chain; empty for null
     */
    public static List<Throwable> chain(Throwable failure) {
        List<Throwable> chain = new ArrayList<>();
        Throwable current = failure;
        for (int depth = 0; current != null && depth < MAX_DEPTH; depth++) {
            chain.add(current);
            current = current.getCause();
        }
        return chain;
    }
}
